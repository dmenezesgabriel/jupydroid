#!/usr/bin/env bash
# gradio's verbatim `demo.launch()` answered under the glibc payload's shm-sem preload.
#
#   ANDROID_SERIAL=TABLET_SERIAL scripts/dev-shm-gnu-driver.sh
#
# TABLET ONLY (SM-X216B): the flow runs a `%pip` cell, which needs the arm64 rootfs
# (ADR-0003); the x86_64 emulator falls back to FakeKernelGateway and proves nothing.
#
# **The flow is not the oracle.** The terminal draws to a `Canvas`, so no Maestro assertion
# reads a character off it. The flow redirects `gradio app.py`'s log and an HTTP fetch to a
# file; this driver reads it back with `run-as` and asserts - "Running on local URL" is
# gradio's own verdict that `launch()` got past `Interface.__init__`'s
# `multiprocessing.Lock()`, the call that measured EACCES before libshm_sem_shim.so.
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

OUT="$ROOT/evidence/dev-shm-gnu"
WS="files/spaces/base/home/jupydroid"
echo "=== gnu shm-sem preload, on $MODEL ==="

reset_notebooks
run_flow "$ROOT/.maestro/dev-shm-gnu.yaml" "$OUT"

set +e
read_ws() {
  "$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell \
    "run-as $APP sh -c 'test -f \"$WS/$1\" && cat \"$WS/$1\" || echo \"<absent>\"'" | tr -d '\r'
}
# The verdict file lands after a `sleep` in the typed command, which waitForAnimationToEnd can
# outrace - it returns on the first quiet frame, not on the command finishing. Poll rather than
# read once.
verdict=""
for _ in $(seq 1 20); do
  verdict="$(read_ws gradio-verdict.txt)"
  case "$verdict" in *"<absent>"*|"") sleep 3 ;; *) break ;; esac
done
{
  echo "gradio app.py, launched by name in the terminal:"; echo "$verdict"; echo
} | tee "$OUT/what-the-shell-parsed.txt"

# The mechanism a screenshot cannot show: the wrapper the bridge wrote for the console
# script, carrying the preload the kernelspec writes.
"$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell "run-as $APP sh -c '
  cat files/spaces/base/gnu-bin/gradio 2>&1 || true
'" | tr -d '\r' > "$OUT/the-wrapper.txt"
echo "--- the wrapper ---"; cat "$OUT/the-wrapper.txt"

fail=0
case "$verdict" in
  *"Running on local URL"*"http 200"*) echo "PASS: gradio launch() bound and served under the preload" ;;
  *) echo "FAIL: gradio did not launch and serve: $verdict"; fail=1 ;;
esac
grep -q "libshm_sem_shim.so" "$OUT/the-wrapper.txt" ||
  { echo "FAIL: the gradio wrapper carries no shm-sem preload"; fail=1; }
exit "$fail"
