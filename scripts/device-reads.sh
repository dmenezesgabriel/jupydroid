#!/usr/bin/env bash
# Sourced by the drivers. Not executable on its own.
#
# The device reads every driver shares: the adb invocation for this run, a command in the shell,
# a command in the app's process, the app's pid, a file in the workspace, and a file in the app's
# own storage. One copy means one behaviour across the drivers that used to carry their own.
#
#   . "$ROOT/scripts/device-reads.sh"
#   on_disk notes.py
#   read_on_disk notes.py
#   in_app "ls files"
#
# The caller sets ADB (maestro-run.sh does), APP, NOTEBOOK_DIR, and WS where read_ws is used.
# ANDROID_SERIAL or MAESTRO_DEVICE selects the device, when either is set.

# shellcheck disable=SC2154  # the caller's ADB, APP, NOTEBOOK_DIR and WS
# shellcheck source=scripts/reporting-helpers.sh
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/reporting-helpers.sh"

# The device this driver is driving, as an `adb` invocation.
#
# `$ADB` alone honours `ANDROID_SERIAL`, but a driver run with two devices attached and no serial
# set would ask whichever adb picks - so the serial is passed when there is one.
device_adb() {
  local adb=("$ADB")
  local serial="${MAESTRO_DEVICE:-${ANDROID_SERIAL:-}}"
  if [ -n "$serial" ]; then adb+=(-s "$serial"); fi
  printf '%s\n' "${adb[@]}"
}

adb_shell() { # adb_shell <arguments to adb shell...>
  local adb
  mapfile -t adb < <(device_adb)
  "${adb[@]}" shell "$@"
}

in_app() { # in_app <shell-script>
  adb_shell "run-as $APP sh -c '$1'" | tr -d '\r'
}

app_pid() { # the running app's pid(s), empty when it is not running
  adb_shell pidof "$APP" 2>/dev/null | tr -d '\r'
}

require_app_pid() { # the app's first pid, or fail when it is not running
  local pid
  pid="$(adb_shell pidof "$APP" | tr -d '\r' | awk '{print $1}')"
  [ -n "$pid" ] || fail "no pid for $APP; the process is gone"
  printf '%s\n' "$pid"
}

on_disk() { # on_disk <file in the workspace>
  adb_shell run-as "$APP" "test -e \"$NOTEBOOK_DIR/$1\""
}

app_path_exists() { # app_path_exists <path under the app's data directory>
  adb_shell run-as "$APP" test -e "$1"
}

read_on_disk() { # read_on_disk <file in the workspace>
  adb_shell "run-as $APP cat '$NOTEBOOK_DIR/$1'" | tr -d '\r'
}

read_ws() { # read_ws <file in $WS>
  adb_shell "run-as $APP sh -c 'test -f \"$WS/$1\" && cat \"$WS/$1\" || echo \"<absent>\"'" | tr -d '\r'
}
