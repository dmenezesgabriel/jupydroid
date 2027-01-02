#!/usr/bin/env bash
# Sourced by the drivers. Not executable on its own.
#
# The device state every driver shares: the turn a test sets, the settings it changes, a key
# press, a line a saved file must hold, and the cold start every seeding driver begins with.
# One copy means one behaviour and one restore across the drivers that used to carry their own.
#
#   . "$ROOT/scripts/device-state.sh"
#   trap restore_rotation EXIT
#   rotate_to 1
#
# The caller sets ADB (maestro-run.sh does), and THESIS_HOME where expect_line is used.

# shellcheck disable=SC2154  # the caller's ADB and THESIS_HOME
# shellcheck source=scripts/device-reads.sh
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/device-reads.sh"

DEVICE_STATE_USER_ROTATION=""
DEVICE_STATE_ACCELEROMETER_ROTATION=""
DEVICE_STATE_FONT_SCALE=""
DEVICE_STATE_ROTATION_SAVED=false
DEVICE_STATE_FONT_SCALE_SAVED=false

# Both halves of the turn, read once before the first write. Empty until then, so a driver that
# never rotated restores nothing. A remembered default would leave the tablet rotated away from
# how its owner held it.
read_rotation() {
  [ "$DEVICE_STATE_ROTATION_SAVED" = false ] || return 0
  DEVICE_STATE_USER_ROTATION="$(adb_shell settings get system user_rotation | tr -d '\r')"
  DEVICE_STATE_ACCELEROMETER_ROTATION="$(adb_shell settings get system accelerometer_rotation | tr -d '\r')"
  DEVICE_STATE_ROTATION_SAVED=true
}

# The rotation and the font scale, for a driver that changes either. The turn is read lazily by
# rotate_to; this adds font_scale without rereading values already saved.
save_device_settings() {
  read_rotation
  [ "$DEVICE_STATE_FONT_SCALE_SAVED" = false ] || return 0
  DEVICE_STATE_FONT_SCALE="$(adb_shell settings get system font_scale | tr -d '\r')"
  DEVICE_STATE_FONT_SCALE_SAVED=true
}

read_device_setting() { # read_device_setting <name> - the device's current value, without CR
  adb_shell settings get system "$1" | tr -d '\r'
}

# `settings put ... null` would store the string "null", so an unset value is deleted instead.
# An empty value means the read failed; writing it would blank the setting.
restore_device_setting() { # restore_device_setting <name> <value as read>
  local name="$1" value="$2"
  [ -n "$value" ] || return 0
  if [ "$value" = null ]; then
    adb_shell settings delete system "$name" >/dev/null 2>&1 || true
    return 0
  fi
  adb_shell settings put system "$name" "$value" >/dev/null 2>&1 || true
}

# Both values, as they were read, and only when a turn was asked for. Auto-rotate goes back last:
# on a device that had it, the turn it follows is the sensor's to decide again.
restore_rotation() {
  [ "$DEVICE_STATE_ROTATION_SAVED" = true ] || return 0
  restore_device_setting user_rotation "$DEVICE_STATE_USER_ROTATION"
  restore_device_setting accelerometer_rotation "$DEVICE_STATE_ACCELEROMETER_ROTATION"
  DEVICE_STATE_USER_ROTATION=""
  DEVICE_STATE_ACCELEROMETER_ROTATION=""
  DEVICE_STATE_ROTATION_SAVED=false
}

restore_device() { # the rotation and font scale this driver read before changing
  restore_rotation
  [ "$DEVICE_STATE_FONT_SCALE_SAVED" = true ] || return 0
  restore_device_setting font_scale "$DEVICE_STATE_FONT_SCALE"
  DEVICE_STATE_FONT_SCALE=""
  DEVICE_STATE_FONT_SCALE_SAVED=false
}

rotate_to() { # rotate_to <0=portrait|1=landscape> [settle seconds, default 5]
  read_rotation
  adb_shell settings put system accelerometer_rotation 0
  adb_shell settings put system user_rotation "$1"
  sleep "${2:-5}"
}

# A turn forced by going through landscape first: the tablet turns itself back within a minute,
# and `user_rotation 0` does nothing when it already reads 0 (scripts/diagnostic-detail-driver.sh).
rotate_through_landscape() { # rotate_through_landscape <target rotation> [settle seconds, default 5]
  read_rotation
  adb_shell settings put system accelerometer_rotation 0
  adb_shell settings put system user_rotation 1
  sleep 2
  adb_shell settings put system user_rotation "$1"
  sleep "${2:-5}"
}

key() { # key <keyevent>
  adb_shell input keyevent "$1"
  sleep 1
}

expect_line() { # expect_line <file under THESIS_HOME> <fixed text>
  in_app "cat $THESIS_HOME/$1" | grep -qF -- "$2" ||
    { echo "expected '$2' in $1" >&2; exit 1; }
}

cold_start() { # an empty workspace before the driver's own seeding
  reset_notebooks
}
