#!/usr/bin/env bash
# The four rounded corners, drawn as one box and read off the frame.
#
#   ANDROID_SERIAL=<tablet> nice -n 10 timeout 1800 scripts/terminal-rounded-corners-driver.sh <label>
#
# The terminal draws to a Canvas, so the screenshot is the only frame that shows a corner's shape
# (`docs/architecture/cross-cutting.md` §8.6). This seeds `.maestro/fixtures/rounded-box.txt` - all
# four corners, because the IME collapses a repeated character and a typed `╭──╮` arrives narrower
# than its corners - opens a terminal, cats it, and keeps the frame, the dump and `maestro.log` in
# the run's own output directory for a person to look at.
#
# Install the APK first (`./gradlew :app:assembleDebug`); this installs it with `adb install -r`, so
# every Space and sign-in on the tablet survives.
#
# TABLET ONLY (SM-X216B): only arm64 ships a rootfs (ADR-0003), and the flow runs a shell command.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

LABEL="${1:-run}"
EVIDENCE="${EVIDENCE_ROOT:-$ROOT/evidence/terminal-rounded-corners}/$LABEL"
APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"

[ -f "$APK" ] || { echo "no APK at $APK - run ./gradlew :app:assembleDebug"; exit 1; }

MODEL="$("$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM-X216B) ;;
  *) echo "this flow draws in the kernel's terminal: SM-X216B, not $MODEL" >&2; exit 1 ;;
esac

"$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} install --no-incremental -r "$APK" >/dev/null
reset_notebooks
seed_file "$ROOT/.maestro/fixtures/rounded-box.txt" rounded-box.txt
run_flow "$ROOT/.maestro/terminal-rounded-corners.yaml" "$EVIDENCE"

echo "frames in $EVIDENCE"
