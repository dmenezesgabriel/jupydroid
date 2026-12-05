#!/usr/bin/env bash
# The runtime journey's shared navigation: every Space process with its arguments, the Stop that
# ends it, and the force-stop that closes what the Stop leaves. Sourced, never run - the caller
# defines ROOT, APP, OUT, adb_shell, ADB_DEVICE, fail, center_of, tap_center, tap_label and
# wait_center, and has sourced footprint-ui.sh.
#
#   . scripts/footprint-runtime.sh
#   stop_base
#   settle_after_stop
#
# `stop_base` is the Space's own control; `settle_after_stop` force-stops only when the Stop left
# something (the language server, whose pipes keep it alive), and `kill_base` force-stops on
# purpose, which is how a killed server is measured. No function ever reboots or wipes a device,
# because the tablet is the user's own.
set -euo pipefail

# shellcheck disable=SC2154 # the caller's APP, OUT, adb_shell, ADB_DEVICE, fail and node readers

space_processes() { # space_processes - every process whose arguments name a Space's part
  adb_shell ps -A -o PID,ARGS | tr -d '\r' | grep -E 'jupyter_server|jupydroid_kernel|pylsp|libproot\.so|zsh|bash' || true
}

require_clean_processes() { # require_clean_processes <when>
  local left
  left="$(space_processes)"
  if [ -n "$left" ]; then
    printf '%s\n' "$left" >"$OUT/leftover-processes.txt"
    fail "a Space process survived $1; expected none, got: $(printf '%s' "$left" | head -3)"
  fi
  echo "no Space process remains $1"
}

settle_after_stop() { # settle_after_stop - the Stop's leftovers, ended by closing their app pipes
  local left waited=0
  left="$(space_processes)"
  if [ -z "$left" ]; then
    echo "no Space process remains Stop"
    return 0
  fi
  printf '%s\n' "$left" >"$OUT/leftover-processes-after-stop.txt"
  echo "Stop left $(printf '%s' "$left" | head -2); force-stopping the app to close their pipes" >&2
  adb_shell am force-stop "$APP"
  while [ "$waited" -lt 20 ]; do
    sleep 1
    waited=$((waited + 1))
    left="$(space_processes)"
    [ -n "$left" ] || break
  done
  printf '%s\n' "$left" >"$OUT/leftover-processes-after-force-stop.txt"
  if [ -n "$left" ]; then
    fail "a Space process survived Stop and a force-stop; expected the app's pipes to end it"
  fi
  echo "the Stop's leftovers stopped ${waited}s after the app was force-stopped"
}

kill_base() { # kill_base - a deliberate force-stop, then the wait for every Space process to end
  local left waited=0
  adb_shell am force-stop "$APP"
  while [ "$waited" -lt 20 ]; do
    sleep 1
    waited=$((waited + 1))
    left="$(space_processes)"
    [ -z "$left" ] || continue
    echo "every Space process ended ${waited}s after the force-stop"
    return 0
  done
  printf '%s\n' "$left" >"$OUT/leftover-processes-after-kill.txt"
  fail "a Space process survived the force-stop; expected the app's pipes to end it"
}

hide_keyboard() { # hide_keyboard - BACK hides an IME; with none shown it would leave the tab
  local waited=0
  while adb_shell dumpsys input_method | grep -q "mInputShown=true"; do
    adb_shell input keyevent 4 > /dev/null 2>&1 || true
    sleep 1
    waited=$((waited + 1))
    [ "$waited" -lt 5 ] || return 1
  done
  return 0
}

stop_base() {
  local center
  hide_keyboard || true
  if center="$(center_of "More" --on-screen)"; then
    tap_center "$center"
    sleep 1
  fi
  tap_label "Spaces" --on-screen || return 1
  # The list's own heading reads "Spaces" too; the base row is what the leave landed on.
  wait_center "Open Base (base)" 30 > /dev/null || return 1
  if center="$(center_of "Stop Base (base)" --enabled)"; then
    tap_center "$center"
    wait_center "Run Base (base)" 90 > /dev/null || return 1
  fi
  sleep 2
}

ensure_spaces_home() { # ensure_spaces_home - the home, whichever surface the launch restored
  for _ in 1 2 3 4; do
    if center_of "Run Base (base)" --on-screen > /dev/null; then
      return 0
    fi
    if center_of "Stop Base (base)" --on-screen > /dev/null; then
      return 0
    fi
    hide_keyboard || true
    tap_label "Spaces" --on-screen || true
    sleep 1
  done
  return 1
}
