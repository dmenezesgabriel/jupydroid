#!/usr/bin/env bash
# **Stop → Run → Stop → Run in one sitting, and the app is still the app afterwards.**
#
# A Space's spawn socket is an abstract name the app's process binds. Its close used to return
# with the accept loop still parked in `accept()`, and a parked call keeps the socket, so the name
# stayed bound: the next Run's bind answered `Address already in use`, the `IOException` reached
# the `running` collector on `applicationScope`, and the process died
# (`docs/architecture.md`'s `GAP-233`). The flow drives that sequence and then runs a cell, so a
# green run says the second start served rather than only that nothing crashed.
#
#   scripts/space-stop-run-twice-driver.sh
#
# TABLET ONLY (SM-X216B): the last step runs a cell, and only arm64 ships a rootfs - on x86_64 the
# app falls back to `FakeKernelGateway`, which echoes the source back.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

MODEL="$("$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B|SM-X216B) ;;
  *) echo "refused: this driver must run on the tablet (SM-X216B); this is '$MODEL'"; exit 1 ;;
esac

EVIDENCE="${EVIDENCE_ROOT:-$ROOT/evidence/jd143-stop-run-twice/demo}"
mkdir -p "$EVIDENCE"

# Emptying the workspace is the suite's isolation rule (scripts/check_driver_isolation.py): the
# seeded notebook has to be the one the flow opens, and a `Stop Run Twice.ipynb` left by an
# earlier run carries the outputs `42` this flow asserts on.
reset_notebooks
seed_notebook "$ROOT/.maestro/fixtures/real-kernel.ipynb" "Stop Run Twice"

flow_status=0
run_flow "$ROOT/.maestro/space-stop-run-twice.yaml" "$EVIDENCE" || flow_status=$?

# Both halves of the claim, on the whole session rather than on what the screenshots show: the
# app's own lifecycle log, and a fatal exception if the process died. `-c` before the flow would
# have been better, but the launch happens inside it; the tag filter keeps this to this app.
"$ADB" shell logcat -d -s JupydroidSpace AndroidRuntime >"$EVIDENCE/logcat.txt" 2>/dev/null || true
if grep -qF "Address already in use" "$EVIDENCE/logcat.txt"; then
  echo "a spawn socket bind was refused; the close did not free its name" >&2
  exit 1
fi
if grep -qE "FATAL EXCEPTION.*com\.jupydroid\.app|Process: com\.jupydroid\.app" "$EVIDENCE/logcat.txt"; then
  echo "the app's process died during the flow" >&2
  exit 1
fi

exit "$flow_status"
