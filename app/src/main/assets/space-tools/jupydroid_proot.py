#!/usr/bin/env python3
"""jupydroid-proot - the PD_PROOT_BIN shim: asks the app to run a proot for this Space.

proot cannot trace a tracee, so a proot-distro command inside a Space runs this instead of
a nested proot. It connects to the app's per-Space abstract socket
(`jupydroid-proot-<JUPYDROID_SPACE_ID>`, installed by `SocketProotLauncherService`), sends
one JSON request header carrying the proot argv it was invoked with, its cwd and the guest
environment, then relays framed stdio, signals and the exit status both ways. When stdin
is a tty it also opens a pty and hands the slave fd over by SCM_RIGHTS so the guest gets
a real terminal.

Exit status is the guest's own; a dead connection without an Exited frame is a 1.
"""

import array
import fcntl
import json
import os
import select
import signal
import socket
import struct
import sys
import termios
import tty
from collections.abc import Mapping
from types import FrameType
from typing import Any

FRAME_STDIN = 1
FRAME_STDIN_EOF = 2
FRAME_STDOUT = 3
FRAME_STDERR = 4
FRAME_EXITED = 5
FRAME_SIGNAL = 6

SPACE_ID_VARIABLE = "JUPYDROID_SPACE_ID"

# Inside the Space's own rootfs, written by JupydroidProotShim.install: the channel that
# survives a caller whose env never carried the variable - proot-distro execs its proot
# under a clean login env (proot-distro@f8abdd9 proot_distro/commands/login/__init__.py).
SPACE_ID_FILE = "/etc/jupydroid/space-id"
# The Space's loader overrides (LD_PRELOAD shims) and app channels (JUPYDROID_*) name
# paths and sockets that only exist inside the Space itself - a guest that inherited them
# would preload libraries absent from its own rootfs. Everything else flows through as
# proot would have passed it.
GUEST_ENV_STRIPPED = ("LD_", "JUPYDROID_")
CHUNK = 65536
RELAYED_SIGNALS = (signal.SIGINT, signal.SIGTERM, signal.SIGQUIT, signal.SIGHUP)


def space_id_of(environ: Mapping[str, str]) -> str | None:
    """The Space's id: its variable first - every process the app launches carries it -
    then `SPACE_ID_FILE`, which is what a proot-distro-spawned invocation finds.
    """
    if environ.get(SPACE_ID_VARIABLE):
        return environ[SPACE_ID_VARIABLE]
    try:
        with open(SPACE_ID_FILE) as fh:
            return fh.read().strip() or None
    except OSError:
        return None


def socket_name(space_id: str) -> str:
    """The abstract-namespace name `SocketProotLauncherService.socketNameFor` binds."""
    return f"jupydroid-proot-{space_id}"


def guest_environ(environ: Mapping[str, str]) -> dict[str, str]:
    """The caller's environment minus the Space's own loader overrides and channels."""
    return {k: v for k, v in environ.items() if not k.startswith(GUEST_ENV_STRIPPED)}


def connect(space_id: str) -> socket.socket:
    """The app's abstract socket for this Space - `\0` names the abstract namespace."""
    sock = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
    sock.connect("\0" + socket_name(space_id))
    return sock


def send_request(sock: socket.socket, argv: list[str], environ: Mapping[str, str]) -> None:
    """The request header `SiblingLaunchCodec` reads: u32be length + JSON."""
    body = json.dumps(
        {
            "argv": argv,
            "cwd": os.getcwd(),
            "env": guest_environ(environ),
            "pty": os.isatty(0),
        }
    ).encode()
    sock.sendall(struct.pack(">I", len(body)) + body)


def send_frame(sock: socket.socket, kind: int, payload: bytes = b"") -> None:
    sock.sendall(struct.pack(">BI", kind, len(payload)) + payload)


def recv_exact(sock: socket.socket, count: int) -> bytes:
    """Exactly `count` bytes; a short read means the service went away."""
    parts: list[bytes] = []
    while count > 0:
        chunk = sock.recv(count)
        if not chunk:
            raise ConnectionError("the launch service ended the connection")
        parts.append(chunk)
        count -= len(chunk)
    return b"".join(parts)


def recv_frame(sock: socket.socket) -> tuple[int, bytes]:
    kind, length = struct.unpack(">BI", recv_exact(sock, 5))
    return kind, recv_exact(sock, length)


def relay_signals(sock: socket.socket) -> None:
    """Job-control signals that reach this shim go to the guest as Signal frames."""
    for signo in RELAYED_SIGNALS:

        def forward(_received: int, _frame: FrameType | None, sent: int = signo) -> None:
            send_frame(sock, FRAME_SIGNAL, struct.pack(">I", sent))

        signal.signal(signo, forward)


def forward_frame(kind: int, payload: bytes) -> int | None:
    """A service frame to a terminal fd; the Exited status when the guest is done."""
    if kind == FRAME_STDOUT:
        os.write(1, payload)
        return None
    if kind == FRAME_STDERR:
        os.write(2, payload)
        return None
    if kind == FRAME_EXITED:
        return int(struct.unpack(">I", payload)[0])
    return None


def relay_stream(sock: socket.socket) -> int:
    """Non-tty half of the pump: stdin becomes Stdin frames, its EOF StdinEof once."""
    watching: list[Any] = [sock, 0]
    while True:
        for ready in select.select(watching, [], [])[0]:
            if ready == sock:
                status = forward_frame(*recv_frame(sock))
                if status is not None:
                    return status
            else:
                data = os.read(0, CHUNK)
                if data:
                    send_frame(sock, FRAME_STDIN, data)
                else:
                    send_frame(sock, FRAME_STDIN_EOF)
                    watching = [sock]


def open_pty_slave(sock: socket.socket) -> int:
    """A pty whose slave fd rides to the service as ancillary data; returns the master."""
    master, slave = os.openpty()
    fcntl.ioctl(slave, termios.TIOCSWINSZ, fcntl.ioctl(0, termios.TIOCGWINSZ, b"\0" * 8))
    slave_bytes = array.array("i", [slave]).tobytes()
    sock.sendmsg([b"\0"], [(socket.SOL_SOCKET, socket.SCM_RIGHTS, slave_bytes)])
    os.close(slave)
    return master


def drain(master: int) -> None:
    """Output the kernel still buffers on the master once the guest's side is gone."""
    while select.select([master], [], [], 0)[0]:
        try:
            chunk = os.read(master, CHUNK)
        except OSError:
            return
        if not chunk:
            return
        os.write(1, chunk)


def relay_pty(sock: socket.socket, master: int) -> int:
    """Tty half: terminal input feeds the master, guest output comes back from it."""
    saved = termios.tcgetattr(0)
    tty.setraw(0)
    watching: list[Any] = [sock, master, 0]
    status: int | None = None
    try:
        while status is None:
            for ready in select.select(watching, [], [])[0]:
                if ready == sock:
                    status = forward_frame(*recv_frame(sock))
                elif ready == master:
                    try:
                        os.write(1, os.read(master, CHUNK))
                    except OSError:
                        watching = [sock, 0]
                else:
                    data = os.read(0, CHUNK)
                    if data:
                        os.write(master, data)
                    else:
                        watching = [sock, master]
        drain(master)
    finally:
        termios.tcsetattr(0, termios.TCSANOW, saved)
        os.close(master)
    return status


def main(argv: list[str] | None = None, environ: Mapping[str, str] | None = None) -> int:
    argv = sys.argv[1:] if argv is None else argv
    environ = os.environ if environ is None else environ
    space_id = space_id_of(environ)
    if not space_id:
        print(
            f"jupydroid-proot: ${SPACE_ID_VARIABLE} is unset and {SPACE_ID_FILE} "
            "is absent - the app exports the id one way or the other",
            file=sys.stderr,
        )
        return 2
    try:
        sock = connect(space_id)
        # Handlers before the header leaves: a caller that sees its request land may
        # signal immediately after, and the handlers must already be in place.
        relay_signals(sock)
        send_request(sock, argv, environ)
    except OSError as failure:
        print(f"jupydroid-proot: the launch service is unreachable: {failure}", file=sys.stderr)
        return 1
    try:
        if os.isatty(0):
            return relay_pty(sock, open_pty_slave(sock))
        return relay_stream(sock)
    except (OSError, ConnectionError) as failure:
        print(f"jupydroid-proot: {failure}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
