#!/bin/sh
# opencode 1.19.3's linux-arm64-musl build at /usr/local/bin/opencode, for a flow that runs its TUI.
#
# The same build, from the same tarball, that `.maestro/fixtures/opencode-probe.sh` installs for the
# Chat agent's ACP probe: 1.19.3 is the version the report's screenshots were taken on, so a capture
# of its splash is comparable with them. Idempotent - an installed binary is left alone, and the
# version it is prints either way.
#
# `/usr/local/bin` is on a Space's PATH (app/src/main/java/com/jupydroid/app/data/space/SpaceRuntime.kt).
set -eu

VERSION=1.19.3
BIN=/usr/local/bin/opencode

if [ ! -x "$BIN" ]; then
  # python3 rather than busybox wget: the image's certifi is the CA bundle a Space already trusts.
  python3 - "https://registry.npmjs.org/opencode-linux-arm64-musl/-/opencode-linux-arm64-musl-$VERSION.tgz" /tmp/opencode.tgz <<'EOF'
import shutil, ssl, sys, urllib.request
import certifi
context = ssl.create_default_context(cafile=certifi.where())
with urllib.request.urlopen(sys.argv[1], context=context) as answer, open(sys.argv[2], "wb") as out:
    shutil.copyfileobj(answer, out)
EOF
  rm -rf /tmp/opencode-pkg
  mkdir -p /tmp/opencode-pkg
  tar -xzf /tmp/opencode.tgz -C /tmp/opencode-pkg
  install -m 755 /tmp/opencode-pkg/package/bin/opencode "$BIN"
  rm -rf /tmp/opencode-pkg /tmp/opencode.tgz
fi

echo "version=$("$BIN" --version)"
