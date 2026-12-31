#!/usr/bin/env bash
# A code cell's frame wraps its line-number gutter and each number sits on its line, in both wrap
# modes, on a notebook shaped like the report that found the fault: `import sys`, a blank line,
# `sys.executable`, and a comment longer than the cell's own width.
#
# Six parts, each left on the screen the driver has to read, because a dump can only be taken of the
# screen in front of it:
#   1. the notebook opened and Settings over it, its switch at the default it ships with;
#   2. the switch tapped off;
#   3. the cell with wrapping off;
#   4. Settings again, still off;
#   5. the switch tapped back on;
#   6. the cell with wrapping on, where the long comment takes two rows.
#
# The switch is never seeded: parts 1 and 4 dump the state each tap starts from, parts 2 and 5 the
# state it left (`scripts/read_settings_switch.py`), so a tap that never landed fails the run instead
# of leaving a frame that cannot be told from the one it meant.
#
# Readings, each off a capture and a dump of the same moment:
#   - the cell's left edge at the field's mid-height is a stroke - neither the page behind the cell
#     nor the cell's own background - so the frame is drawn around the gutter
#     (app/src/main/java/com/jupydroid/app/ui/editor/CodeCellField.kt, `CodeCellArea`);
#   - each number's ink ends on the same row as the code's on its line;
#   - the code field is one text row taller with the wrap on than with it off, for the same notebook.
#
# TWO PANES: the rail's gear is how Settings is reached, and the driver pins landscape. Every device
# setting it writes is put back from what it read first, on the way out.
#
# Runs no cell, so an emulator at >=840dp would be evidence; the tablet is where it runs.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/reporting-helpers.sh
. "$ROOT/scripts/reporting-helpers.sh"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"   # maestro is a JVM tool and needs JAVA_HOME too
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"
# shellcheck source=scripts/rotation-reads.sh
. "$ROOT/scripts/rotation-reads.sh"   # sets "adb" for the reads and the writes below

OUT="$ROOT/evidence/cell-frame-wraps-its-numbers"
SWITCH="Wrap code lines"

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


require_installed_app

rotate_to 1
WIDTH_DP="$(window_width_dp)"
if [ "$WIDTH_DP" -lt 840 ]; then
  echo "skipped: the gear needs two panes and the window is ${WIDTH_DP}dp"
  exit 1
fi
echo "=== a code cell's frame and its numbers, at ${WIDTH_DP}dp ==="

# A stopped app and no store: the switch starts at the default, and nothing on disk states the value
# either tap is about to set.
"${adb[@]}" shell am force-stop "$APP"
reset_notebooks
"${adb[@]}" shell "run-as $APP rm -f $EDITOR_SETTINGS_STORE"
if "${adb[@]}" shell "run-as $APP test -e $EDITOR_SETTINGS_STORE"; then
  fail "$EDITOR_SETTINGS_STORE survived the clean: the switch's starting state would be a seeded one"
fi
seed_notebook "$ROOT/.maestro/fixtures/gutter-lines.ipynb" "gutter-lines"

# The dump of the screen in front of it, the reading a dump can carry, and the frame the flow took.
capture() { # capture <dir> <screenshot>
  local dir="$1" shot="$2"
  "${adb[@]}" shell uiautomator dump /sdcard/cell-frame.xml >/dev/null
  "${adb[@]}" exec-out cat /sdcard/cell-frame.xml >"$dir/window.xml"
  "${adb[@]}" shell rm -f /sdcard/cell-frame.xml
  python3 -I "$ROOT/scripts/read_named_bounds.py" "$dir/window.xml" 240 >"$dir/bounds.txt"
  cp "$dir/$shot" "$dir/screen.png"
}

switch_in() { # switch_in <dir> -> on|off, kept beside the dump
  python3 -I "$ROOT/scripts/read_settings_switch.py" "$1/window.xml" "$SWITCH" | tee "$1/switch.txt"
}

# The code field's own height in dp, off the reading `read_named_bounds.py` printed: the notebook's
# one cell names its field `Code cell`.
field_height_dp() { # field_height_dp <dir>
  python3 -I - "$1/bounds.txt" <<'PY'
import re
import sys

rows = [line for line in open(sys.argv[1]) if line.strip().startswith("Code cell")]
heights = re.findall(r"y \d+-\d+ \((\d+)dp\)", rows[0]) if rows else []
assert heights, "no code field with a height in the dump"
print(heights[0])
PY
}

part() { # part <flow> <dir>
  run_flow "$ROOT/.maestro/$1.yaml" "$OUT/$2" || fail "$1 failed"
}

expect_switch() { # expect_switch <dir> <screenshot> <on|off>
  local dir="$1" shot="$2" wanted="$3" read
  capture "$dir" "$shot"
  read="$(switch_in "$dir")"
  [ "$read" = "$wanted" ] || fail "the settings dump at $dir reads '$read', not '$wanted'"
}

echo "--- the notebook, and the switch at its default ---"
part cell-frame-gutter-lines-open-settings open-settings
expect_switch "$OUT/open-settings" 02-settings-before-the-tap.png on

echo "--- Wrap code lines off ---"
part cell-frame-gutter-lines-wrap-off wrap-off-settings
expect_switch "$OUT/wrap-off-settings" 03-settings-after-the-tap.png off
part cell-frame-gutter-lines-cell-off wrap-off
capture "$OUT/wrap-off" 04-cell-with-wrapping-off.png
python3 -I "$ROOT/scripts/read_cell_frame.py" "$OUT/wrap-off/screen.png" "$OUT/wrap-off/window.xml" |
  tee "$OUT/wrap-off/readings.txt"
FIELD_OFF="$(field_height_dp "$OUT/wrap-off")"

echo "--- Wrap code lines on ---"
part cell-frame-gutter-lines-settings-again settings-again
expect_switch "$OUT/settings-again" 05-settings-before-the-tap-back-on.png off
part cell-frame-gutter-lines-wrap-on wrap-on-settings
expect_switch "$OUT/wrap-on-settings" 06-settings-after-the-tap-back-on.png on
part cell-frame-gutter-lines-cell-on wrap-on
capture "$OUT/wrap-on" 07-cell-with-wrapping-back-on.png
python3 -I "$ROOT/scripts/read_cell_frame.py" "$OUT/wrap-on/screen.png" "$OUT/wrap-on/window.xml" |
  tee "$OUT/wrap-on/readings.txt"
FIELD_ON="$(field_height_dp "$OUT/wrap-on")"

[ "$FIELD_ON" -gt "$FIELD_OFF" ] ||
  fail "the code field is ${FIELD_ON}dp with wrapping on and ${FIELD_OFF}dp with it off: the long line wrapped in neither"
echo "code field: ${FIELD_OFF}dp with wrapping off, ${FIELD_ON}dp with it on, one text row apart"
echo "the frame wraps the gutter and each number stands on its line, in both wrap modes"
