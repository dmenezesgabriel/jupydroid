#!/usr/bin/env bash
# Boots the x86_64 emulator cold, installs the debug APK, gives it a wide two-pane frame and runs
# the J3 driver's UI half on it. The guest has no arm64 Space, so the transcript states are skipped
# there; they are the tablet's.
#
#   devjob scripts/footprint-dev36-long-session-driver.sh <label> [cycles]
#
# Run it through `devjob`: it starts the emulator, and the job is what kills what a boot leaves
# behind. The APK is the one `:app:assembleDebug` last built; this driver installs, never builds.
#
# **A frame of 800x1000 at the emulator's 160 dpi**, so the app draws both panes: its rule is
# Expanded only (`PaneDirective.kt`), and a one-pane window hides the bar that mints a second tab.
# Rotated to `user_rotation 1` that is 1000x800 dp, the wide frame the journey starts on; the
# driver's own rotation states then measure the same two widths the tablet does.
#
# A measurement, not a gate. The output stays under the local evidence root and is never committed.
# NOT A SUITE FLOW: it needs a required positional argument that names its mode or evidence.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LABEL="${1:-}"
CYCLES="${2:-3}"
WIDE_SIZE="${WIDE_SIZE:-800x1000}"
[ -n "$LABEL" ] || { echo "usage: $0 <label> [cycles]" >&2; exit 2; }
[[ "$CYCLES" =~ ^[1-9][0-9]*$ ]] || { echo "cycles must be a positive integer, got '$CYCLES'" >&2; exit 2; }

# shellcheck source=scripts/dev36.sh
. "$ROOT/scripts/dev36.sh"

OUT="${EVIDENCE_ROOT:-$ROOT/evidence/footprint}/dev36-long-session-$LABEL"
mkdir -p "$OUT"

restore_window() {
  "$ADB" -s "$DEV36_SERIAL" shell wm size reset >/dev/null 2>&1 || true
  "$ADB" -s "$DEV36_SERIAL" shell wm density reset >/dev/null 2>&1 || true
  "$ADB" -s "$DEV36_SERIAL" shell settings put system accelerometer_rotation 1 >/dev/null 2>&1 || true
}
trap 'restore_window; dev36_stop' EXIT

dev36_start "$OUT/emulator.log"
dev36_prepare_display
dev36_install_debug_apk "$OUT/install.txt"

"$ADB" -s "$DEV36_SERIAL" shell "wm size $WIDE_SIZE"
"$ADB" -s "$DEV36_SERIAL" shell wm density reset >/dev/null
"$ADB" -s "$DEV36_SERIAL" shell settings put system accelerometer_rotation 0
"$ADB" -s "$DEV36_SERIAL" shell settings put system user_rotation 1
sleep 5

EVIDENCE_ROOT="$OUT" ANDROID_SERIAL="$DEV36_SERIAL" TRANSCRIPT=0 \
  "$ROOT/scripts/footprint-long-session-driver.sh" "$LABEL" "$CYCLES"
echo "evidence: $OUT"
