#!/usr/bin/env bash
# The notebook fixture a footprint driver puts into a Space and opens, through the app's own VIEW
# door: the installed release is not debuggable, so `run-as` cannot write its workspace, and the
# import is the one path that does. Sourced, never run - the caller defines ROOT, APP, ACTIVITY,
# ADB_DEVICE, adb_shell, SCREEN_W, SCREEN_H and OPEN_TIMEOUT_SECONDS, and has sourced
# footprint-ui.sh and footprint-space.sh.
#
#   . scripts/footprint-notebook.sh
#   refresh_fixture "$FIXTURE" "$ROW"
#   open_notebook "$ROW"
#
# The caller decides whether this device may import (the emulator seeds through `run-as` instead);
# `refresh_fixture` itself always imports, so the policy stays with the device that has one.
# `FOOTPRINT_REUSE_FIXTURE=1` keeps the copy the last import left and opens that one, which is what
# an A/B run of two builds needs: the same tree on both sides, with no import between two cycles.
set -euo pipefail

# shellcheck disable=SC2154 # the caller's APP, ACTIVITY, ADB_DEVICE, adb_shell, fail, SCREEN_W, SCREEN_H and OPEN_TIMEOUT_SECONDS

# The browser's row, scrolled into the dumped tree when it is below the fold. A Space's root holds
# whatever the person who owns the tablet left there, and `uiautomator dump` carries only the rows
# the list has composed, so a fixture that sorts last is absent from the dump until the list moves.
# The swipe rides the left pane on the tablet's two-pane window and the only pane on a phone.
reveal_row() { # reveal_row <row> -> prints the row's centre
  local row="$1" center x
  for _ in 1 2 3; do
    if center="$(center_of "$row" --on-screen)"; then
      printf '%s\n' "$center"
      return 0
    fi
    sleep 1
  done
  x=$((SCREEN_W / 6))
  for _ in $(seq 1 10); do
    adb_shell input swipe "$x" "$((SCREEN_H * 3 / 4))" "$x" "$((SCREEN_H / 4))" 250 >/dev/null
    sleep 0.5
    if center="$(center_of "$row" --on-screen)"; then
      printf '%s\n' "$center"
      return 0
    fi
  done
  echo "the file list never showed $row after 10 swipes" >&2
  return 1
}

delete_row() { # delete_row <name> - the browser's row menu, then the dialog's own Delete
  local center
  center="$(reveal_row "$1")" || return 1
  read -r x y <<<"$center"
  adb_shell input swipe "$x" "$y" "$x" "$y" 900 >/dev/null
  sleep 1
  tap_label "Delete" --on-screen || return 1
  sleep 1
  # The dialog's title reads "Delete" too; the button is the lower of the two.
  tap_label "Delete" --on-screen --last || return 1
  sleep 1
  if center_of "$1" --on-screen >/dev/null; then
    echo "$1 is still listed after the delete" >&2
    return 1
  fi
}

import_fixture() { # import_fixture <fixture> <row>
  local fixture="$1" row="$2" media_id
  local remote="/sdcard/Download/$row"
  "${ADB_DEVICE[@]}" push "$fixture" "$remote" >/dev/null
  adb_shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file://$remote" >/dev/null 2>&1 || true
  sleep 2
  media_id="$(adb_shell content query --uri content://media/external/file --projection _id:_display_name |
    grep -F "$row" | grep -m1 -oE '_id=[0-9]+' | cut -d= -f2 | tr -d '\r')"
  [ -n "$media_id" ] || fail "no MediaStore id for $row after the push"
  adb_shell am force-stop "$APP"
  adb_shell "am start -a android.intent.action.VIEW -d 'content://media/external/file/$media_id' -t '*/*' -f 0x1 $APP" \
    >/dev/null
  wait_center "Tab: $row" "$OPEN_TIMEOUT_SECONDS" >/dev/null || fail "the import never opened $row"
  adb_shell am force-stop "$APP"
}

refresh_fixture() { # refresh_fixture <fixture> <row> - the previous copy removed, then this one imported
  local fixture="$1" row="$2" center
  if [ "${FOOTPRINT_REUSE_FIXTURE:-0}" = 1 ]; then
    # An A/B run must open the same tree on both sides, and an import between two cycles changes
    # the tab it opens in; the copy already in the Space is the fixture the last import made.
    echo "reusing the $row already in the Space, as FOOTPRINT_REUSE_FIXTURE asks" >&2
    return 0
  fi
  launch_app
  open_space
  if center="$(reveal_row "$row")"; then
    echo "removing the previous $row so this run starts from the fixture" >&2
    delete_row "$row" || fail "could not remove the previous $row"
  fi
  adb_shell am force-stop "$APP"
  echo "importing $row through the app's VIEW door" >&2
  import_fixture "$fixture" "$row"
}

open_notebook() { # open_notebook <row> - the Spaces home, then the row, then its tab
  local row="$1" center
  open_space
  center="$(reveal_row "$row")" || fail "the browser never listed $row"
  tap_center "$center"
  wait_center "Tab: $row" "$OPEN_TIMEOUT_SECONDS" >/dev/null || fail "$row never opened"
}
