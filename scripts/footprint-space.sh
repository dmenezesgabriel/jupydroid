#!/usr/bin/env bash
# The Spaces home navigation a footprint driver needs: start base and wait for the Stop that says
# it returned, then enter it and wait for the browser. Sourced, never run - the caller defines
# `fail` and has already sourced `footprint-ui.sh` for the node readers.
#
#   . scripts/footprint-space.sh
#   open_space
#
# The waits are the reference's own device lessons, not padding: a card is found as soon as it is
# laid out but a tap before it settles is swallowed, and Stop is drawn only once Run has returned.
# A real server's first start on the tablet is long, so the Stop wait is 90 seconds.
set -euo pipefail

# shellcheck disable=SC2154 # the caller's fail, adb_shell, APP, ACTIVITY, center_of, tap_center and wait_center

# Launching is the first step of reaching a Space; the caller names the app and its activity.
launch_app() {
  adb_shell am force-stop "$APP"
  sleep 1
  adb_shell am start -n "$ACTIVITY" >/dev/null
  # What a start restores is the last document as often as the Spaces home - a force-stop keeps
  # the task's saved state - and the rail's Spaces row is the one way back that does not depend on
  # what was open. Asked until a face of the Base card answers, because the first tap can land
  # before the rail is laid out.
  local center
  for _ in $(seq 1 15); do
    if center_of "Run Base (base)" --on-screen >/dev/null 2>&1 ||
      center_of "Stop Base (base)" --on-screen >/dev/null 2>&1; then
      return 0
    fi
    center="$(center_of "Spaces" --on-screen)" || { sleep 2; continue; }
    tap_center "$center"
    sleep 2
  done
}

start_base() { # start_base - Run, and wait for the Stop that means it returned
  local center
  if center="$(wait_center "Run Base (base)" 20 --enabled)"; then
    # The row is found as soon as it is laid out; a tap before the card settles is swallowed.
    sleep 2
    center="$(center_of "Run Base (base)" --enabled)" || center=""
    [ -z "$center" ] || tap_center "$center"
  fi
  for _ in 1 2 3; do
    if wait_center "Stop Base (base)" 90 --enabled >/dev/null; then
      return 0
    fi
    echo "Run did not start base; tapping Run again" >&2
    center="$(center_of "Run Base (base)" --enabled)" || return 1
    tap_center "$center"
  done
  return 1
}

open_space() {
  local center
  start_base || fail "base never started; Stop never appeared"
  # The tap that leaves the home can be swallowed while the card is still settling, so a tap that
  # did not land is retried rather than treated as a dead server.
  for _ in 1 2 3; do
    center="$(center_of "Open Base (base)")" || break
    tap_center "$center"
    if wait_center "Workspace" 20 >/dev/null 2>&1; then
      return 0
    fi
    echo "Open did not leave the Spaces home; tapping again" >&2
  done
  fail "base never opened; the browser never showed"
}
