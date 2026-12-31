#!/usr/bin/env bash
# Sourced by the rotation drivers. Not executable on its own.
#
# What each driver does to the device and reads back from it: the turn that relaunches the
# activity, the app's pid that says the process was not relaunched with it, the tab strip's order
# as the window itself reports it, and where every named node sits. It sets "adb", the device's own
# adb command line.
#
#   . "$ROOT/scripts/maestro-run.sh"
#   . "$ROOT/scripts/rotation-reads.sh"
#   trap restore_rotation EXIT
#   rotate_to 0

# shellcheck source=scripts/device-reads.sh
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/device-reads.sh"

mapfile -t adb < <(device_adb)

# What the device was set to before the first `rotate_to`, both halves of it: the turn is the user's
# setting too, and a driver that restored a remembered default would leave a tablet rotated away
# from how its owner held it. Read lazily - the 301 drivers that source this file and never rotate
# pay no read - and empty until then, which is how `restore_rotation` knows there is nothing to put
# back.
ORIGINAL_USER_ROTATION=""
ORIGINAL_ACCELEROMETER_ROTATION=""

read_rotation() {
  [ -z "$ORIGINAL_ACCELEROMETER_ROTATION" ] || return 0
  ORIGINAL_USER_ROTATION="$("${adb[@]}" shell settings get system user_rotation | tr -d '\r')"
  ORIGINAL_ACCELEROMETER_ROTATION="$("${adb[@]}" shell settings get system accelerometer_rotation | tr -d '\r')"
}

rotate_to() { # rotate_to <0=portrait|1=landscape>
  read_rotation
  "${adb[@]}" shell settings put system accelerometer_rotation 0
  "${adb[@]}" shell settings put system user_rotation "$1"
  sleep 5
}

# Both values, as they were read, and only when a turn was asked for. Auto-rotate goes back last: on
# a device that had it, the turn it follows is the sensor's to decide again.
restore_rotation() {
  [ -n "$ORIGINAL_ACCELEROMETER_ROTATION" ] || return 0
  restore_rotation_setting user_rotation "$ORIGINAL_USER_ROTATION"
  restore_rotation_setting accelerometer_rotation "$ORIGINAL_ACCELEROMETER_ROTATION"
  ORIGINAL_USER_ROTATION=""
  ORIGINAL_ACCELEROMETER_ROTATION=""
}

# `settings put ... null` would store the string "null", so an unset value is deleted instead.
restore_rotation_setting() { # restore_rotation_setting <name> <value as read>
  if [ "$2" = null ]; then
    "${adb[@]}" shell settings delete system "$1"
    return 0
  fi
  "${adb[@]}" shell settings put system "$1" "$2"
}

# The strip's tabs, left to right by their bounds in the window - "Tab: <title>" is each one's
# accessible name, so this is the order a screen reader would walk them in too.
tab_order() {
  "${adb[@]}" shell uiautomator dump /sdcard/rotation-window.xml >/dev/null
  "${adb[@]}" exec-out cat /sdcard/rotation-window.xml | python3 -I -c '
import re, sys
tabs = re.findall(r"content-desc=\"Tab: ([^\"]*)\"[^>]*bounds=\"\[(\d+),", sys.stdin.read())
print(", ".join(title for title, _ in sorted(tabs, key=lambda tab: int(tab[1]))))'
}

# Every named node of the window, top to bottom in dp, and how many answer to "Settings", into
# [out]/window.xml and [out]/bounds.txt (`read_named_bounds.py`; SM-X216B is 240 dpi).
dump_named_bounds() { # dump_named_bounds <out-dir>
  "${adb[@]}" shell uiautomator dump /sdcard/named-bounds.xml >/dev/null
  "${adb[@]}" exec-out cat /sdcard/named-bounds.xml >"$1/window.xml"
  "${adb[@]}" shell rm -f /sdcard/named-bounds.xml
  python3 -I "$ROOT_DIR/read_named_bounds.py" "$1/window.xml" 240 | tee "$1/bounds.txt"
}
