#!/usr/bin/env bash
# The node readers a footprint driver drives the app with: dump the window, find a named node, tap
# it. Sourced, never run - the caller defines ROOT, ADB_DEVICE, adb_shell, OUT and WORK first, and
# keeps its own evidence directory and trap.
#
#   . scripts/footprint-ui.sh
#   tap_label "New Launcher" --on-screen
#   wait_center "Terminal input" 20
#
# The label is matched by `ui_node_center.py`, which reads a node's `text` or `content-desc`; the
# flags it accepts are passed through unchanged. A dump is written to `$WORK/ui.xml` and kept there
# on a timeout, so a failed wait leaves the frame it timed out on under `$OUT`.
set -euo pipefail

# shellcheck disable=SC2154 # the caller's adb_shell and ADB_DEVICE, documented above

dump_ui() { # dump_ui <file>
  adb_shell uiautomator dump /sdcard/footprint-ui.xml >/dev/null 2>&1 || return 1
  "${ADB_DEVICE[@]}" exec-out cat /sdcard/footprint-ui.xml >"$1"
}

center_of() { # center_of <label> [--enabled] [--focused] [--on-screen]
  local label="$1" dump="$WORK/ui.xml"
  shift
  dump_ui "$dump" || return 1
  python3 "$ROOT/scripts/ui_node_center.py" "$dump" "$label" "$@"
}

wait_center() { # wait_center <label> <timeout-s> [flags...]
  local label="$1" timeout="$2" waited=0 center
  shift 2
  while [ "$waited" -lt "$timeout" ]; do
    if center="$(center_of "$label" "$@")"; then
      printf '%s\n' "$center"
      return 0
    fi
    sleep 2
    waited=$((waited + 2))
  done
  echo "timed out after ${timeout}s waiting for a node containing '$label'" >&2
  cp "$WORK/ui.xml" "$OUT/timeout-$(printf '%s' "$label" | tr -c '[:alnum:]' '-').xml" 2>/dev/null || true
  return 1
}

tap_center() { # tap_center "x y"
  local x y
  read -r x y <<<"$1"
  adb_shell input tap "$x" "$y"
}

tap_label() { # tap_label <label> [flags...]
  local label="$1" center
  shift
  center="$(center_of "$label" "$@")" || return 1
  tap_center "$center"
}
