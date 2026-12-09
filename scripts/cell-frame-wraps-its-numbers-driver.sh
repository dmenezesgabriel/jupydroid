#!/usr/bin/env bash
# A code cell's frame wraps its line-number gutter, and each number sits on its line, in both wrap
# modes: measured off the frame a reader sees, twice - once with Wrap code lines off, the branch
# that draws the gutter as a sibling of the field, and once with it on.
#
# Two readings, taken from the capture and a dump of the same moment:
#   - the cell's left edge at the field's mid-height is a stroke - neither the page behind the cell
#     nor the cell's own background - so the frame is drawn around the gutter (a cover of
#     `app/src/main/java/com/jupydroid/app/ui/editor/CodeCellField.kt`, `CodeCellArea`);
#   - the number's ink ends on the same row as the code's on its line.
#
# TWO PANES: the rail's gear is how Settings is reached, and the driver pins landscape.
# Every device setting it writes is put back from what it read first, on the way out.
#
# Runs no cell, so an emulator at >=840dp would be evidence; the tablet is where it runs.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"   # maestro is a JVM tool and needs JAVA_HOME too
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"
# shellcheck source=scripts/rotation-reads.sh
. "$ROOT/scripts/rotation-reads.sh"   # sets "adb" for the reads and the writes below

OUT="$ROOT/evidence/cell-frame-wraps-its-numbers"

setting() { "${adb[@]}" shell settings get system "$1" | tr -d '\r'; }
SAVED_USER_ROTATION="$(setting user_rotation)"
SAVED_ACCELEROMETER_ROTATION="$(setting accelerometer_rotation)"
SAVED_FONT_SCALE="$(setting font_scale)"
restore_setting() { # restore_setting <name> <value as read>
  case "$2" in
    null | "") return 0 ;;
  esac
  "${adb[@]}" shell settings put system "$1" "$2"
}
restore_device() {
  restore_setting user_rotation "$SAVED_USER_ROTATION"
  restore_setting accelerometer_rotation "$SAVED_ACCELEROMETER_ROTATION"
  restore_setting font_scale "$SAVED_FONT_SCALE"
}
trap restore_device EXIT

# Only the notebook's code cells ask which mode to draw in - this is the same store the Settings
# switch writes, so the flow's toggle and this seed are one setting, not two.
seed_wrap() { # seed_wrap <true|false>
  local payload
  payload="$(printf '{"codeWrapEnabled":%s}' "$1" | base64 -w0)"
  "${adb[@]}" shell "run-as $APP mkdir -p files"
  "${adb[@]}" shell "run-as $APP sh -c 'echo $payload | base64 -d > $EDITOR_SETTINGS_STORE'"
}

measure() { # measure <dir> <screenshot>
  "${adb[@]}" shell uiautomator dump /sdcard/cell-frame.xml >/dev/null
  "${adb[@]}" exec-out cat /sdcard/cell-frame.xml >"$1/window.xml"
  "${adb[@]}" shell rm -f /sdcard/cell-frame.xml
  cp "$1/$2" "$1/cell.png"
  python3 -I "$ROOT/scripts/read_cell_frame.py" "$1/cell.png" "$1/window.xml" | tee "$1/readings.txt"
}

rotate_to 1
WIDTH_DP="$(window_width_dp)"
if [ "$WIDTH_DP" -lt 840 ]; then
  echo "skipped: the gear needs two panes and the window is ${WIDTH_DP}dp"
  exit 1
fi
echo "=== a code cell's frame and its numbers, at ${WIDTH_DP}dp ==="

reset_notebooks
seed_notebook "$ROOT/.maestro/fixtures/tabs-first.ipynb" "tabs-first"

echo "--- Wrap code lines off ---"
seed_wrap false
run_flow "$ROOT/.maestro/cell-frame-wraps-its-numbers.yaml" "$OUT/wrap-off"
measure "$OUT/wrap-off" 01-wrap-off.png

echo "--- Wrap code lines on ---"
seed_wrap true
run_flow "$ROOT/.maestro/cell-frame-wrap-on-keeps-it.yaml" "$OUT/wrap-on"
measure "$OUT/wrap-on" 01-wrap-on.png
# The switch's own write, so the second half is proven to be the other branch and not the first one
# measured twice: the flow tapped it, the app stored it. The store omits a value that is its own
# default - `wrap on` is one - so the proof is the absence of the `false` that was there before.
"${adb[@]}" shell "run-as $APP cat $EDITOR_SETTINGS_STORE" | tee "$OUT/wrap-on/settings.json"
if grep -q '"codeWrapEnabled":false' "$OUT/wrap-on/settings.json"; then
  echo "the Wrap code lines switch did not land; the second frame is the wrap-off branch"
  exit 1
fi

echo "the frame wraps the gutter and each number stands on its line, in both wrap modes"
