#!/bin/sh
# Installs the official Google Colab CLI (googlecolab/google-colab-cli, Apache-2.0) into a Space
# as a terminal tool, with the app-supplied keyring backend its OAuth token needs. Upstream's
# auth.py keeps the token only in an OS keyring; a Space has no Secret Service, so this script
# writes our own keyring entry-point plugin into the Space's user site - the plugin talks over an
# abstract socket to the app's Android Keystore service. It also installs openssh-client when the
# image lacks ssh/ssh-keygen so `colab ssh` can work or give its own key guidance, and a BROWSER
# helper that states what `colab url --open` needs instead of opening a browser from inside the
# Space.
set -eu

COLAB_VERSION=0.8.1

# `--user` is explicit: a stopped non-base Space has no usr/pip.conf yet, and PYTHONUSERBASE is
# /pkgs, so the package and its console script land in pkgs/ (kept across rootfs upgrades,
# ADR-0231) with pkgs/bin first on PATH. PIP_BREAK_SYSTEM_PACKAGES comes from SpaceRuntime's env.
timeout -s KILL 1500 python3 -m pip install --user --no-cache-dir "google-colab-cli==$COLAB_VERSION"

if ! command -v ssh >/dev/null 2>&1 || ! command -v ssh-keygen >/dev/null 2>&1; then
  timeout -s KILL 600 apk add --no-cache openssh-client
fi

SITE=$(python3 -m site --user-site)
mkdir -p "$SITE/jupydroid_keyring-1.0.dist-info"

cat > "$SITE/jupydroid_keyring.py" <<'PY'
"""Jupydroid Space keyring backend: the app's Android Keystore behind an abstract socket."""

from __future__ import annotations

import json
import os
import socket
import struct
from typing import Any, Optional

from keyring.backend import KeyringBackend
from keyring.credentials import SimpleCredential
from keyring.errors import KeyringError, NoKeyringError, PasswordDeleteError, PasswordSetError

SOCKET_PREFIX = "jupydroid-keyring-"
SPACE_ID_PATH = "/etc/jupydroid/space-id"
SOCKET_TIMEOUT_SECONDS = 10.0


class JupydroidKeyring(KeyringBackend):
    """Stores secrets through the app's Android Keystore over a Space-scoped unix socket."""

    priority = 20

    def _space_id(self) -> str:
        space_id = os.environ.get("JUPYDROID_SPACE_ID", "").strip()
        if space_id:
            return space_id
        try:
            with open(SPACE_ID_PATH, "r", encoding="utf-8") as handle:
                space_id = handle.read().strip()
        except OSError as error:
            raise NoKeyringError(f"cannot read {SPACE_ID_PATH}: {error}") from error
        if not space_id:
            raise NoKeyringError(f"{SPACE_ID_PATH} is empty; expected the Space id")
        return space_id

    def _read_exact(self, sock: socket.socket, size: int) -> bytes:
        chunks = []
        remaining = size
        while remaining > 0:
            chunk = sock.recv(remaining)
            if not chunk:
                raise NoKeyringError("keyring service closed the connection before its reply ended")
            chunks.append(chunk)
            remaining -= len(chunk)
        return b"".join(chunks)

    def _call(self, request: dict[str, Any]) -> dict[str, Any]:
        payload = json.dumps(request, ensure_ascii=False).encode("utf-8")
        address = "\0" + SOCKET_PREFIX + self._space_id()
        try:
            with socket.socket(socket.AF_UNIX, socket.SOCK_STREAM) as sock:
                sock.settimeout(SOCKET_TIMEOUT_SECONDS)
                sock.connect(address)
                sock.sendall(struct.pack(">I", len(payload)) + payload)
                header = self._read_exact(sock, 4)
                (size,) = struct.unpack(">I", header)
                if size > 1048576:
                    raise NoKeyringError(f"keyring reply of {size} bytes exceeds 1048576")
                body = self._read_exact(sock, size)
        except OSError as error:
            raise NoKeyringError(f"Jupydroid keyring is unavailable: {error}") from error
        reply = json.loads(body.decode("utf-8"))
        if reply.get("kind") == "failed":
            raise KeyringError(str(reply.get("message", "keyring service failed")))
        return reply

    def get_password(self, service: str, username: str) -> Optional[str]:
        reply = self._call({"operation": "get", "service": service, "username": username})
        if reply.get("kind") == "found":
            return str(reply["password"])
        return None

    def get_credential(self, service: str, username: Optional[str]) -> Optional[SimpleCredential]:
        if username is None or not username:
            return None
        password = self.get_password(service, username)
        if password is None:
            return None
        return SimpleCredential(username, password)

    def set_password(self, service: str, username: str, password: str) -> None:
        reply = self._call(
            {"operation": "set", "service": service, "username": username, "password": password}
        )
        if reply.get("kind") != "stored":
            raise PasswordSetError(f"keyring service refused the save: {reply}")

    def delete_password(self, service: str, username: str) -> None:
        reply = self._call({"operation": "delete", "service": service, "username": username})
        if reply.get("kind") == "deleted" and reply.get("removed"):
            return
        raise PasswordDeleteError(f"no password stored for {service}/{username}")
PY

cat > "$SITE/jupydroid_keyring-1.0.dist-info/METADATA" <<'EOF'
Metadata-Version: 2.1
Name: jupydroid-keyring
Version: 1.0
Summary: Jupydroid Space keyring backend backed by the app's Android Keystore
EOF

cat > "$SITE/jupydroid_keyring-1.0.dist-info/entry_points.txt" <<'EOF'
[keyring.backends]
jupydroid = jupydroid_keyring
EOF

mkdir -p /usr/local/bin
cat > /usr/local/bin/jupydroid-open-url <<'EOF'
#!/bin/sh
# The Space has no desktop browser to launch; `colab url --open` still prints the URL and this
# says plainly what to do with it, rather than opening a full-screen browser that freezes the app.
printf 'jupydroid: open this URL in the device browser: %s\n' "$1" >&2
EOF
chmod 0755 /usr/local/bin/jupydroid-open-url

selected=$(python3 -c 'import keyring; print(type(keyring.get_keyring()).__name__)')
if [ "$selected" != "JupydroidKeyring" ]; then
  echo "jupydroid_keyring plugin is not the selected keyring backend (got '$selected')" >&2
  exit 1
fi

# The script's own verdict, and the probe's whole question: `colab` on PATH and answering.
path=$(command -v colab 2>/dev/null) || {
  echo "colab is not on PATH after install" >&2
  exit 1
}
echo "installed $path"
timeout -s KILL 15 colab version
