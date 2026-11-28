#!/usr/bin/env bash
# A fresh `%pip` console script answered by name in a terminal that was already open.
#
#   ANDROID_SERIAL=TABLET_SERIAL scripts/gnu-script-bridge-driver.sh
#
# TABLET ONLY (SM-X216B): the flow runs a cell, which needs the arm64 rootfs (ADR-0003). On the
# x86_64 emulator `MainActivity` falls back to `FakeKernelGateway` and a run proves nothing.
#
# **The flow is not the oracle.** The terminal draws to a `Canvas`, so no Maestro assertion reads
# a character off it. The flow redirects `pyflakes --version` to a file; this driver reads it back
# with `run-as` and asserts, and also dumps the wrapper the bridge wrote - the mechanism a
# screenshot of a terminal cannot show.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

MODEL="$("$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B|SM-X216B) ;;
  *) echo "refused: this driver must run on the tablet (SM-X216B); this is '$MODEL'" >&2; exit 1 ;;
esac

OUT="$ROOT/evidence/gnu-script-bridge"
WS="files/spaces/base/home/jupydroid"
echo "=== gnu console-script bridge, on $MODEL ==="

reset_notebooks
run_flow "$ROOT/.maestro/gnu-script-bridge.yaml" "$OUT"

set +e
read_ws() {
  "$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell \
    "run-as $APP sh -c 'test -f \"$WS/$1\" && cat \"$WS/$1\" || echo \"<absent>\"'" | tr -d '\r'
}
version="$(read_ws pyflakes-version.txt)"
{
  echo "pyflakes --version, typed in the terminal that was open during %pip:"; echo "$version"; echo
} | tee "$OUT/what-the-shell-parsed.txt"

# What the bridge left behind - the claim the frames only show the effect of: a same-named
# `#!/bin/sh` wrapper per `pkgs-gnu/bin` script, exec'ing it under the glibc kernel env.
"$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell "run-as $APP sh -c '
  cat files/spaces/base/gnu-bin/pyflakes 2>&1 || true
'" | tr -d '\r' > "$OUT/the-wrapper.txt"
echo "--- the wrapper ---"; cat "$OUT/the-wrapper.txt"

fail=0
case "$version" in
  *[0-9]*"rc=0"*) echo "PASS: pyflakes answered by name in the already-open terminal" ;;
  *) echo "FAIL: pyflakes did not run by name: $version"; fail=1 ;;
esac
grep -q "exec env" "$OUT/the-wrapper.txt" ||
  { echo "FAIL: no exec wrapper at files/spaces/base/gnu-bin/pyflakes"; fail=1; }
exit "$fail"
