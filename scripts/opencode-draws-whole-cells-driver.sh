#!/usr/bin/env bash
# opencode 1.19.3's splash byte stream, recorded out of a Space's own terminal on the tablet.
#
# The terminal draws to a Canvas, so what a screencap shows is the only readable frame of it
# (`docs/architecture/cross-cutting.md` §8.6, and the report's own screenshots for `GAP-245`). This
# drives the real app, records what opencode wrote into the pty with
# `scripts/record_terminal_stream.py`, and keeps both: a frame and a UI dump every few seconds while
# it draws, and the stream itself with the grid it was drawn at - the two things a replay needs.
#
#   nice -n 10 timeout 1800 scripts/opencode-draws-whole-cells-driver.sh [evidence subdirectory]
#
# TABLET ONLY (SM-X216B): only arm64 ships a rootfs (ADR-0003), and opencode's musl build is arm64.
# The app must be built first: `./gradlew :app:assembleDebug`. It is installed in place
# (`adb install -r`), so every sign-in in the app's other Spaces survives.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/reporting-helpers.sh
. "$ROOT/scripts/reporting-helpers.sh"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

EVIDENCE="${EVIDENCE_ROOT:-$ROOT/evidence/jd-157-t1}/${1:-run}"
FLOWS="$ROOT/.maestro"
APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
STREAM="$NOTEBOOK_DIR/opencode-stream.bin"
SIZE="$NOTEBOOK_DIR/capture-size.txt"
MARKER="$NOTEBOOK_DIR/capture-done.txt"

# Frames per run and the gap between them: opencode's splash draws within seconds of the recorder
# starting, the install before it is the part that takes a minute, and 45 x 4 s outlasts both.
FRAMES=45
FRAME_SECONDS=4


workspace_has() {
  "${DEVICE_ADB[@]}" shell "run-as $APP test -e \"$1\"" >/dev/null 2>&1
}

device_text() {
  "${DEVICE_ADB[@]}" shell "run-as $APP cat \"$1\" 2>/dev/null" | tr -d '\r' || true
}

MODEL="$("$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B | SM-X216B) ;;
  *) fail "refused: this driver must run on the tablet (SM-X216B); this is '$MODEL'" ;;
esac
[ -f "$APK" ] || fail "no APK at $APK: build it with ./gradlew :app:assembleDebug"

mapfile -t DEVICE_ADB < <(device_adb)
require_installed_app
require_unlocked_device
mkdir -p "$EVIDENCE"
"${DEVICE_ADB[@]}" install --no-incremental -r "$APK" 2>&1 | tr -d '\r' >"$EVIDENCE/install.txt"

reset_notebooks
seed_file "$ROOT/.maestro/fixtures/opencode-install.sh" opencode-install.sh
seed_file "$ROOT/scripts/record_terminal_stream.py" record_terminal_stream.py
seed_file "$ROOT/.maestro/fixtures/rounded-box.txt" rounded-box.txt

run_flow "$FLOWS/opencode-draws-whole-cells.yaml" "$EVIDENCE"

# Every screen change while the recorder runs: a frame and the dump of the same moment, so a
# difference between what the pixels show and what the tree holds is visible in the evidence.
frame=0
while [ "$frame" -lt "$FRAMES" ]; do
  workspace_has "$MARKER" && break
  frame=$((frame + 1))
  name="$(printf 'frame-%02d' "$frame")"
  "${DEVICE_ADB[@]}" exec-out screencap -p >"$EVIDENCE/$name.png"
  "${DEVICE_ADB[@]}" shell uiautomator dump /sdcard/jd-157.xml >/dev/null 2>&1 || true
  "${DEVICE_ADB[@]}" pull /sdcard/jd-157.xml "$EVIDENCE/$name.xml" >/dev/null 2>&1 || true
  sleep "$FRAME_SECONDS"
done
"${DEVICE_ADB[@]}" shell rm -f /sdcard/jd-157.xml || true

wait_for_workspace_text "capture-done.txt" "rc=" 180 || fail "the recorder never finished; see $EVIDENCE/maestro.log"

# `exec-out` rather than `shell`: a pty would rewrite the stream's line endings and the replay would
# be of a different stream than opencode wrote.
"${DEVICE_ADB[@]}" exec-out "run-as $APP cat \"$STREAM\"" >"$EVIDENCE/opencode-stream.bin"
device_text "$SIZE" >"$EVIDENCE/capture-size.txt"
device_text "$NOTEBOOK_DIR/install.txt" >"$EVIDENCE/opencode-install.txt"
device_text "$MARKER" >"$EVIDENCE/capture-done.txt"

[ -s "$EVIDENCE/opencode-stream.bin" ] || fail "the recorder wrote no stream"
grep -Eq '^columns=[0-9]+ rows=[0-9]+$' "$EVIDENCE/capture-size.txt" ||
  fail "the recorder's size file names no grid: $(cat "$EVIDENCE/capture-size.txt")"

{
  echo "stream-bytes=$(wc -c <"$EVIDENCE/opencode-stream.bin")"
  echo "grid=$(cat "$EVIDENCE/capture-size.txt")"
  echo "frames=$frame"
  echo "recorder=$(cat "$EVIDENCE/capture-done.txt")"
  echo "opencode=$(cat "$EVIDENCE/opencode-install.txt")"
} | tee "$EVIDENCE/summary.txt"
