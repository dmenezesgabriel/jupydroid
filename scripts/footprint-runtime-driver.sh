#!/usr/bin/env bash
# J5's first half, weighed on the tablet: the Space server's start, its kernel's spawn and socket
# handshake, and the PSS, RSS and idle CPU of the server, its kernel(s), the language server and a
# terminal, three times over.
#
#   ANDROID_SERIAL=<serial> scripts/footprint-runtime-driver.sh <label> [cycles]
#
# The installed release is not debuggable, so the instrumented probe
# (`app/src/androidTest/java/com/jupydroid/app/data/space/ServerBootProbeDeviceTest.kt`) cannot run
# in its process and its keystore is not local; the same quantities are read from the platform's
# counters instead. The boot intervals come from the app's own `JupydroidSpace` stage lines, which
# `cold_path_report.py` parses; each process's totals come from `dumpsys meminfo <pid>` and its CPU
# from two `/proc/<pid>/stat` snapshots (`scripts/read_space_processes.py`). A cell run is arm64's
# alone, so the driver refuses anything but the tablet (ADR-0003).
#
# **A measurement, not a gate** (ADR-0067), and the output stays under the local evidence root
# (ADR-0132). Nothing on screen changes, so there is no Maestro flow; the app is driven with real
# `adb` input and every state is captured as a screenshot and a UI dump.
#
# The fixture's cell is run with Ctrl+Enter because a notebook's kernel and language server start on
# its first execution, not on its open: the cell prints one marker, so the wait is for that output
# rather than for a hope.
#
# Every cycle ends with the Space's own Stop, and then a force-stop when anything remains: the Stop
# ends the server, and the force-stop closes the pipes a language server reads, so it exits. A
# process that survives both is recorded (`leftover-processes-after-*.txt`) rather than reset away;
# no device is rebooted or wiped, because the tablet is the user's own.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ADB="${ADB:-$(command -v adb 2> /dev/null || true)}"
[ -n "$ADB" ] || ADB="$HOME/Android/Sdk/platform-tools/adb"
APP="com.jupydroid.app"
ACTIVITY="$APP/.MainActivity"
FIXTURE="$ROOT/.maestro/fixtures/footprint-runtime.ipynb"
ROW="Footprint Runtime.ipynb"
SOURCE_LABEL="# footprint-runtime:"
LABEL="${1:-}"
CYCLES="${2:-3}"
SETTLE_SECONDS="${SETTLE_SECONDS:-13}"
IDLE_SECONDS="${IDLE_SECONDS:-30}"
OPEN_TIMEOUT_SECONDS="${OPEN_TIMEOUT_SECONDS:-180}"

[ -n "$LABEL" ] || { echo "usage: $0 <label> [cycles]" >&2; exit 2; }
[[ "$CYCLES" =~ ^[1-9][0-9]*$ ]] || { echo "cycles must be a positive integer, got '$CYCLES'" >&2; exit 2; }
[[ "$SETTLE_SECONDS" =~ ^[0-9]+$ ]] || { echo "SETTLE_SECONDS must be a whole number, got '$SETTLE_SECONDS'" >&2; exit 2; }
[[ "$IDLE_SECONDS" =~ ^[1-9][0-9]*$ ]] || { echo "IDLE_SECONDS must be a positive integer, got '$IDLE_SECONDS'" >&2; exit 2; }
[ -f "$FIXTURE" ] || { echo "no fixture at $FIXTURE; expected scripts/make_space_dirs_notebook.py to have written it" >&2; exit 1; }

ADB_DEVICE=("$ADB")
[ -z "${ANDROID_SERIAL:-}" ] || ADB_DEVICE+=(-s "$ANDROID_SERIAL")
adb_shell() { "${ADB_DEVICE[@]}" shell -n "$@"; }
fail() { echo "$*" >&2; exit 1; }

SERIAL="$("${ADB_DEVICE[@]}" get-serialno | tr -d '\r')"
MODEL="$(adb_shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B|SM-X216B) ;;
  *) fail "refused: $MODEL has no arm64 Space rootfs; a Space's processes there are fakes (ADR-0003)" ;;
esac

OUT="${EVIDENCE_ROOT:-$ROOT/evidence/footprint}/runtime-$SERIAL-$LABEL"
WORK="$OUT/.work"
mkdir -p "$OUT" "$WORK"

{
  echo "serial=$SERIAL"
  adb_shell getprop ro.product.model
  adb_shell getprop ro.product.cpu.abi
  adb_shell getprop ro.build.version.sdk
  adb_shell getprop ro.build.type
  adb_shell dumpsys package "$APP" | grep -m1 versionName
  echo "commit=$(git -C "$ROOT" rev-parse HEAD)"
} | tr -d '\r' >"$OUT/device.txt"
adb_shell wm size | tr -d '\r' >"$OUT/wm-size.txt"
adb_shell wm density | tr -d '\r' >"$OUT/wm-density.txt"

# --- the shared node readers, Spaces navigation and fixture import ----------------------------

# shellcheck source=scripts/footprint-ui.sh
. "$ROOT/scripts/footprint-ui.sh"
# shellcheck source=scripts/footprint-space.sh
. "$ROOT/scripts/footprint-space.sh"
# shellcheck source=scripts/footprint-notebook.sh
. "$ROOT/scripts/footprint-notebook.sh"

# --- device reads -----------------------------------------------------------------------------

capture_state() { # capture_state <path-without-extension> - the frame and the tree at one moment
  "${ADB_DEVICE[@]}" exec-out screencap -p >"$1.png"
  dump_ui "$1.xml" || true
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

# --- the idle window --------------------------------------------------------------------------

candidate_pids() { # candidate_pids <ps.txt> - the rows worth a stat and a meminfo, a superset
  awk 'NR > 1 && /jupyter_server|jupydroid_kernel|pylsp|libproot\.so|zsh|bash/ { print $1 }' "$1"
}

measure_idle() { # measure_idle <state-dir> - PSS once, CPU over IDLE_SECONDS
  local dir="$1" before after pid
  mkdir -p "$dir"
  before="$(date +%s.%N)"
  adb_shell ps -A -o PID,PPID,RSS,ARGS | tr -d '\r' >"$dir/ps-before.txt"
  adb_shell getconf CLK_TCK | tr -d '\r' >"$dir/clock-ticks.txt"
  while read -r pid; do
    [ -n "$pid" ] || continue
    adb_shell cat "/proc/$pid/stat" 2> /dev/null | tr -d '\r' >"$dir/stat-$pid-before.txt" || true
    adb_shell dumpsys meminfo "$pid" >"$dir/meminfo-$pid.txt" 2>&1 || true
  done < <(candidate_pids "$dir/ps-before.txt")
  echo "idling ${IDLE_SECONDS}s" >&2
  sleep "$IDLE_SECONDS"
  while read -r pid; do
    [ -n "$pid" ] || continue
    adb_shell cat "/proc/$pid/stat" 2> /dev/null | tr -d '\r' >"$dir/stat-$pid-after.txt" || true
  done < <(candidate_pids "$dir/ps-before.txt")
  after="$(date +%s.%N)"
  adb_shell ps -A -o PID,PPID,RSS,ARGS | tr -d '\r' >"$dir/ps-after.txt"
  awk -v start="$before" -v end="$after" 'BEGIN { printf "%.3f\n", end - start }' >"$dir/elapsed-seconds.txt"
}

# --- one runtime cycle ------------------------------------------------------------------------

open_terminal() {
  local center
  if center="$(center_of "More" --on-screen)"; then
    tap_center "$center"
    sleep 1
    tap_label "New terminal" --on-screen || return 1
  else
    # Two panes keep the launcher in its own tab; the notebook has taken the active one.
    tap_label "Launcher" --on-screen || return 1
    sleep 1
    tap_label "Terminal" --on-screen || return 1
  fi
  wait_center "Terminal input" 60 > /dev/null
  # The terminal's input autofocuses; the IME rises over the rail's foot, where Spaces sits.
  hide_keyboard || true
  sleep 0.5
}

enter_workspace() { # enter_workspace - Open, then the Files pane; the Space is already running
  local center
  for _ in 1 2 3; do
    center="$(center_of "Open Base (base)")" || return 1
    tap_center "$center"
    if wait_center "Files" 20 > /dev/null; then
      return 0
    fi
    echo "Open did not leave the Spaces home; tapping again" >&2
  done
  return 1
}

open_notebook_here() { # open_notebook_here - the workspace's row, then its tab
  local center
  enter_workspace || return 1
  center="$(wait_center "$ROW" 30)" || return 1
  tap_center "$center"
  wait_center "Tab: $ROW" "$OPEN_TIMEOUT_SECONDS" > /dev/null
}

run_probe_cell() { # run_probe_cell - Ctrl+Enter, then the cell's own printed marker  local center
  for _ in 1 2 3 4; do
    center="$(center_of "$SOURCE_LABEL" --on-screen)" || return 1
    tap_center "$center"
    sleep 0.7
    if center_of "$SOURCE_LABEL" --focused > /dev/null; then
      break
    fi
  done
  adb_shell input keycombination 113 66 > /dev/null
  adb_shell input keyevent 111 > /dev/null 2>&1 || true
  wait_center "footprint-runtime" "$OPEN_TIMEOUT_SECONDS" --text-view > /dev/null
}

wait_for_language_server() { # wait_for_language_server - pylsp is lazy; give it 60 s, then say so
  local waited=0
  while [ "$waited" -lt 60 ]; do
    if adb_shell ps -A -o ARGS | tr -d '\r' | grep -q pylsp; then
      return 0
    fi
    sleep 2
    waited=$((waited + 2))
  done
  echo "no pylsp after 60 s; the report will show the language server absent" >&2
}

require_running_parts() { # require_running_parts - the runtime the reading is about must be up
  local processes
  processes="$(adb_shell ps -A -o ARGS | tr -d '\r')"
  grep -q -- '-m jupyter_server' <<<"$processes" || fail "no jupyter_server after the probe cell; expected one"
  grep -q -- '-m jupydroid_kernel' <<<"$processes" || fail "no jupydroid_kernel after the probe cell; expected one"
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

run_cycle() { # run_cycle <n> - one cold runtime, weighed and then stopped
  local number="$1" dir="$OUT/cycle-$1"
  mkdir -p "$dir/idle"
  echo "=== cycle $number: launch, Run, notebook, terminal, ${IDLE_SECONDS}s idle ===" >&2
  adb_shell am force-stop "$APP"
  sleep 1
  adb_shell logcat -c > /dev/null 2>&1 || true
  launch_app
  ensure_spaces_home || fail "the Spaces home never came back after launch"
  capture_state "$dir/01-spaces-home"
  start_base || fail "base never started; Stop never appeared"
  capture_state "$dir/02-base-running"
  open_notebook_here || fail "$ROW never opened after base started"
  capture_state "$dir/03-notebook"
  run_probe_cell || fail "the probe cell never took input or never printed its marker"
  wait_for_language_server
  require_running_parts
  capture_state "$dir/03b-kernel-up"
  open_terminal || fail "the launcher never opened a terminal"
  capture_state "$dir/04-terminal"
  adb_shell free -m | tr -d '\r' >"$dir/free.txt"
  adb_shell dumpsys diskstats >"$dir/diskstats.txt"
  adb_shell dumpsys meminfo "$APP" >"$dir/app-meminfo.txt"
  echo "settling ${SETTLE_SECONDS}s before the idle window" >&2
  sleep "$SETTLE_SECONDS"
  measure_idle "$dir/idle"
  capture_state "$dir/05-idle"
  adb_shell logcat -d >"$dir/logcat.txt" 2> /dev/null || true
  python3 "$ROOT/scripts/read_space_processes.py" "$dir/idle" >"$dir/processes.txt"
  stop_base || fail "the Space never stopped; Run never came back"
  settle_after_stop
}

# --- preparation: the fixture in the workspace, with nothing else running ---------------------

prepare_import() { # prepare_import - the VIEW door into the open Space, then the tab it opened
  local remote="/sdcard/Download/$ROW" media_id
  "${ADB_DEVICE[@]}" push "$FIXTURE" "$remote" > /dev/null
  adb_shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file://$remote" > /dev/null 2>&1 || true
  sleep 2
  media_id="$(adb_shell content query --uri content://media/external/file --projection _id:_display_name |
    grep -F "$ROW" | grep -m1 -oE '_id=[0-9]+' | cut -d= -f2 | tr -d '\r')"
  [ -n "$media_id" ] || fail "no MediaStore id for $ROW after the push"
  adb_shell "am start -a android.intent.action.VIEW -d 'content://media/external/file/$media_id' -t '*/*' -f 0x1 $APP" \
    > /dev/null
  wait_center "Tab: $ROW" "$OPEN_TIMEOUT_SECONDS" > /dev/null || fail "the import never opened $ROW"
}

remove_fixture_copies() { # remove_fixture_copies - every Footprint Runtime row an earlier import left
  local rows name
  dump_ui "$WORK/ui.xml" || fail "no dump to look for earlier $ROW copies in"
  rows="$(grep -oE 'text="Footprint Runtime[0-9]*\.ipynb"' "$WORK/ui.xml" | sed 's/^text="//; s/"$//' | sort -u)"
  while read -r name; do
    [ -n "$name" ] || continue
    echo "removing the previous $name" >&2
    delete_row "$name" || fail "could not remove the previous $name"
  done <<<"$rows"
}

prepare_device() {
  local center
  echo "preparing $ROW in the Space's workspace; no device reset" >&2
  launch_app
  ensure_spaces_home || fail "the Spaces home never came back before the import"
  if center="$(center_of "Stop Base (base)" --enabled)"; then
    tap_center "$center"
    wait_center "Run Base (base)" 90 > /dev/null || fail "base never stopped before the import"
    sleep 2
    settle_after_stop
  fi
  start_base || fail "base never started for the import"
  enter_workspace || fail "the workspace never opened for the import"
  remove_fixture_copies
  prepare_import
  stop_base || fail "the imported Space never stopped"
  settle_after_stop
  require_clean_processes "the preparation"
}

prepare_device
for cycle in $(seq 1 "$CYCLES"); do
  run_cycle "$cycle"
done

python3 "$ROOT/scripts/footprint_runtime_report.py" "$OUT" | tee "$OUT/summary.txt"
echo "evidence: $OUT"
