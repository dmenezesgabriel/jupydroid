#!/usr/bin/env bash
# Sourced by the drivers. Not executable on its own.
#
# The screen evidence every driver shares: the view hierarchy, a screenshot, and both from one
# moment. One copy means one behaviour across the drivers that used to carry their own.
#
#   . "$ROOT/scripts/device-evidence.sh"
#   dump_hierarchy "$EVIDENCE/hierarchy.xml"
#   capture_screenshot "$EVIDENCE/screen.png"
#   capture_state "$EVIDENCE/01-home"
#
# The caller sets ADB (maestro-run.sh does). ANDROID_SERIAL or MAESTRO_DEVICE selects the device,
# when either is set.

# shellcheck disable=SC2154  # the caller's ADB
# shellcheck source=scripts/device-reads.sh
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/device-reads.sh"

dump_hierarchy() { # dump_hierarchy <destination file> - the view tree, pulled to [destination]
  local destination="$1" remote="/sdcard/device-evidence.xml" adb status=0 attempt
  mapfile -t adb < <(device_adb)
  mkdir -p "$(dirname "$destination")"
  # `uiautomator dump` can exit 0 without writing while the window animates; retry a missing pull.
  for attempt in 1 2 3; do
    status=0
    "${adb[@]}" shell uiautomator dump "$remote" >/dev/null 2>&1 || { status=$?; break; }
    if "${adb[@]}" pull "$remote" "$destination" >/dev/null 2>&1; then
      status=0
      break
    fi
    status=1
    if [ "$attempt" -lt 3 ]; then sleep 1; fi
  done
  "${adb[@]}" shell rm -f "$remote" >/dev/null 2>&1 || true
  return "$status"
}

capture_screenshot() { # capture_screenshot <destination png> - the frame as the device draws it
  local destination="$1" adb
  mapfile -t adb < <(device_adb)
  mkdir -p "$(dirname "$destination")"
  "${adb[@]}" exec-out screencap -p >"$destination"
}

capture_state() { # capture_state <base path without extension> - the frame and the tree together
  local base="$1"
  capture_screenshot "$base.png"
  dump_hierarchy "$base.xml" || true
}
