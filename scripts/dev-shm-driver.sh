#!/usr/bin/env bash
# POSIX shm/sem answered by the terminal's own musl python3 over the bound /dev/shm.
#
#   ANDROID_SERIAL=TABLET_SERIAL scripts/dev-shm-driver.sh
#
# TABLET ONLY (SM-X216B): only arm64 ships a rootfs (ADR-0003); the x86_64 emulator runs no
# Space at all, so a probe there proves nothing.
#
# **The flow is not the oracle.** The terminal draws to a `Canvas`, so no Maestro assertion
# reads a character off it. The flow redirects the probe's output to a file; this driver reads
# it back with `run-as` and asserts, and also lists the Space's `dev-shm` host-side - the
# directory the bound /dev/shm really is.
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

OUT="$ROOT/evidence/dev-shm"
WS="files/spaces/base/home/jupydroid"
echo "=== /dev/shm bind + sem publish, on $MODEL ==="

reset_notebooks
run_flow "$ROOT/.maestro/dev-shm.yaml" "$OUT"

set +e
read_ws() {
  "$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell \
    "run-as $APP sh -c 'test -f \"$WS/$1\" && cat \"$WS/$1\" || echo \"<absent>\"'" | tr -d '\r'
}
probe="$(read_ws shm-probe.txt)"
{
  echo "python3 Lock()+SharedMemory probe, typed in the terminal:"; echo "$probe"; echo
} | tee "$OUT/what-the-shell-parsed.txt"

# What the claim is made of host-side: the dir bound over the guest's /dev/shm, and whatever
# published names the shm/sem machinery left in it before unlink.
"$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell "run-as $APP sh -c '
  ls -la files/spaces/base/dev-shm/ 2>&1 || true
'" | tr -d '\r' > "$OUT/the-bound-dir.txt"
echo "--- files/spaces/base/dev-shm ---"; cat "$OUT/the-bound-dir.txt"

fail=0
case "$probe" in
  *"lock ok; shm ok"*"rc=0"*) echo "PASS: sem_open + shm_open worked in the terminal's python3" ;;
  *) echo "FAIL: the shm/sem probe did not complete: $probe"; fail=1 ;;
esac
case "$probe" in
  *"mp"*|*"psm_"*) : ;;
  *) echo "FAIL: no published sem/shm name listed under /dev/shm: $probe"; fail=1 ;;
esac
exit "$fail"
