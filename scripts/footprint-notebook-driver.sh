#!/usr/bin/env bash
# J2, the notebook path weighed on one device: open a fixture notebook with stored outputs, scroll
# it, edit its image cell and its text cell, run a cell (the tablet only), then idle. Each state is
# one directory under `cycle-<n>/` holding the platform's own readings - `dumpsys meminfo`,
# `dumpsys gfxinfo`, two `/proc/<pid>/stat` snapshots and the interval between them - beside a
# screenshot, a UI dump and the logcat.
#
#   ANDROID_SERIAL=<serial> scripts/footprint-notebook-driver.sh <label> [cycles]
#
# The tablet runs the installed release. It has no arm64 rootfs on the x86_64 emulator, so a cell
# run is the tablet's alone; `dev36` runs the UI half through
# `scripts/footprint-dev36-notebook-driver.sh`, which seeds the workspace and calls this driver.
#
# The fixture reaches the tablet through the app's own `.ipynb` import door, because the release is
# not debuggable and `run-as` cannot write its workspace. It is imported once and reused; a rerun
# opens the copy already in `base` rather than importing a second one.
#
# A measurement, not a gate. The output stays under the local evidence root and is never committed.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ADB="${ADB:-$(command -v adb 2>/dev/null || true)}"
[ -n "$ADB" ] || ADB="$HOME/Android/Sdk/platform-tools/adb"
APP="com.jupydroid.app"
ACTIVITY="$APP/.MainActivity"
FIXTURE="$ROOT/.maestro/fixtures/footprint-notebook.ipynb"
ROW="Footprint Notebook.ipynb"
STREAM_LABEL="for number in range(1, 301)"
IMAGE_LABEL="display(Image(data=NOISE))"
RUN_LABEL='print("footprint run")'
LABEL="${1:-}"
CYCLES="${2:-3}"
SETTLE_SECONDS="${SETTLE_SECONDS:-10}"
SCROLL_SWIPES="${SCROLL_SWIPES:-8}"
KEYSTROKES="${KEYSTROKES:-10}"
OPEN_TIMEOUT_SECONDS="${OPEN_TIMEOUT_SECONDS:-180}"
RUN_TIMEOUT_SECONDS="${RUN_TIMEOUT_SECONDS:-180}"
IDLE_SECONDS="${IDLE_SECONDS:-10}"
RUN_TOKEN_BASE="${RUN_TOKEN_BASE:-$((RANDOM * 32768 + RANDOM))}"

[ -n "$LABEL" ] || { echo "usage: $0 <label> [cycles]" >&2; exit 2; }
[[ "$CYCLES" =~ ^[1-9][0-9]*$ ]] || { echo "cycles must be a positive integer, got '$CYCLES'" >&2; exit 2; }

ADB_DEVICE=("$ADB")
[ -z "${ANDROID_SERIAL:-}" ] || ADB_DEVICE+=(-s "$ANDROID_SERIAL")

adb_shell() { "${ADB_DEVICE[@]}" shell "$@"; }
fail() { echo "$*" >&2; exit 1; }

SERIAL="$("${ADB_DEVICE[@]}" get-serialno | tr -d '\r')"
MODEL="$(adb_shell getprop ro.product.model | tr -d '\r')"
TABLET=0
case "$MODEL" in
  SM_X216B|SM-X216B) TABLET=1 ;;
esac
if [ "$TABLET" = 0 ] && [ "${FOOTPRINT_FIXTURE_SEEDED:-}" != "1" ]; then
  fail "refused: $MODEL has no seeded fixture; run scripts/footprint-dev36-notebook-driver.sh, which seeds it"
fi

CLOCK_TICKS="$(adb_shell getconf CLK_TCK | tr -d '\r')"
[[ "$CLOCK_TICKS" =~ ^[1-9][0-9]*$ ]] || fail "no positive CLK_TCK from the device; got '$CLOCK_TICKS'"
OUT="${EVIDENCE_ROOT:-$ROOT/evidence/footprint}/notebook-$SERIAL-$LABEL"
WORK="$OUT/.work"
mkdir -p "$OUT" "$WORK"

{
  echo "serial=$SERIAL"
  adb_shell getprop ro.product.model
  adb_shell getprop ro.product.cpu.abi
  adb_shell getprop ro.build.version.sdk
  adb_shell getprop ro.build.type
  echo "tablet=$TABLET"
  echo "clock_ticks=$CLOCK_TICKS"
} | tr -d '\r' >"$OUT/device.txt"
adb_shell wm size | tr -d '\r' >"$OUT/wm-size.txt"
adb_shell wm density | tr -d '\r' >"$OUT/wm-density.txt"
# `wm size` prints the natural size; the window is the display's current logical frame, which is
# landscape on the tablet. The swipes are in that frame's coordinates.
read -r SCREEN_W SCREEN_H < <(
  adb_shell dumpsys display | sed -n 's/.*logicalFrame=Rect(0, 0 - \([0-9]*\), \([0-9]*\)).*/\1 \2/p' | head -1
)
[[ "$SCREEN_W" =~ ^[1-9][0-9]*$ && "$SCREEN_H" =~ ^[1-9][0-9]*$ ]] ||
  fail "no logical frame from dumpsys display; got '${SCREEN_W:-}'x'${SCREEN_H:-}'"
SWIPE_X=$((SCREEN_W / 2))
SWIPE_TOP=$((SCREEN_H / 4))
SWIPE_BOTTOM=$((SCREEN_H * 3 / 4))
printf 'screen=%sx%s\n' "$SCREEN_W" "$SCREEN_H" >>"$OUT/device.txt"

# --- the two node readers -------------------------------------------------------------------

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

# --- navigation ------------------------------------------------------------------------------

launch_app() {
  adb_shell am force-stop "$APP"
  sleep 1
  adb_shell am start -n "$ACTIVITY" >/dev/null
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

open_notebook() {
  local center
  open_space
  center="$(wait_center "$ROW" 30)" || fail "the browser never listed $ROW"
  tap_center "$center"
  wait_center "Tab: $ROW" "$OPEN_TIMEOUT_SECONDS" >/dev/null || fail "$ROW never opened"
}

hide_keyboard() { adb_shell input keyevent 111 >/dev/null 2>&1 || true; sleep 0.3; }

scroll_top() {
  hide_keyboard
  for _ in $(seq 1 18); do
    adb_shell input swipe "$SWIPE_X" "$SWIPE_TOP" "$SWIPE_X" "$SWIPE_BOTTOM" 200 >/dev/null
    sleep 0.2
  done
}

reveal() { # reveal <source-label> -> prints the centre of its on-screen field
  local label="$1" center
  hide_keyboard
  if center="$(center_of "$label" --on-screen)"; then
    printf '%s\n' "$center"
    return 0
  fi
  scroll_top
  for _ in $(seq 1 30); do
    if center="$(center_of "$label" --on-screen)"; then
      printf '%s\n' "$center"
      return 0
    fi
    adb_shell input swipe "$SWIPE_X" "$SWIPE_BOTTOM" "$SWIPE_X" "$SWIPE_TOP" 250 >/dev/null
    sleep 0.3
  done
  echo "$label never came on screen" >&2
  return 1
}

source_text() { # source_text <label>
  local dump="$WORK/ui.xml"
  dump_ui "$dump" || return 1
  python3 "$ROOT/scripts/ui_node_text.py" "$dump" "$1" 2>/dev/null
}

# A tap that lands on a composed-but-off-screen cell focuses no field, and the keystrokes that
# follow are then notebook command-mode chords - `x` cuts a cell. The field is only typed into
# after a probe says it took the input: `focused="true"` is trusted where it exists (the tablet),
# and a single `q` - which is no chord - that lengthens the source is the emulator's proof. The
# caret goes to the end first, so the probe cannot split the label the reveal searches for.
FOCUS_PROBED=0
focus_cell() { # focus_cell <source-label> [--probe]
  local label="$1" mode="${2:-}" center before after
  center="$(reveal "$label")" || return 1
  for _ in 1 2 3 4; do
    before="$(source_text "$label" 2>/dev/null || true)"
    tap_center "$center"
    sleep 0.7
    adb_shell input keyevent 123 >/dev/null
    if [ "$mode" = "--probe" ]; then
      adb_shell input text q >/dev/null
      sleep 0.5
      after="$(source_text "$label" 2>/dev/null || true)"
      if [ -n "$after" ] && [ "$after" != "$before" ]; then
        FOCUS_PROBED=1
        return 0
      fi
    elif center_of "$label" --focused >/dev/null; then
      FOCUS_PROBED=0
      return 0
    fi
    center="$(center_of "$label" --on-screen)" || return 1
  done
  echo "the field containing $label never took input" >&2
  return 1
}

# --- the fixture on the tablet ---------------------------------------------------------------

import_fixture() {
  local remote="/sdcard/Download/$ROW" media_id
  "${ADB_DEVICE[@]}" push "$FIXTURE" "$remote" >/dev/null
  adb_shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d "file://$remote" >/dev/null 2>&1 || true
  sleep 2
  media_id="$(adb_shell content query --uri content://media/external/file --projection _id:_display_name |
    grep -F "$ROW" | grep -m1 -oE '_id=[0-9]+' | cut -d= -f2 | tr -d '\r')"
  [ -n "$media_id" ] || fail "no MediaStore id for $ROW after the push"
  adb_shell am force-stop "$APP"
  adb_shell "am start -a android.intent.action.VIEW -d 'content://media/external/file/$media_id' -t '*/*' -f 0x1 $APP" \
    >/dev/null
  wait_center "Tab: $ROW" "$OPEN_TIMEOUT_SECONDS" >/dev/null || fail "the import never opened $ROW"
  adb_shell am force-stop "$APP"
}

delete_row() { # delete_row <name> - the browser's row menu, then the dialog's own Delete
  local center
  center="$(wait_center "$1" 20 --on-screen)" || return 1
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

ensure_fixture() {
  local center
  [ "$TABLET" = 1 ] || return 0
  launch_app
  open_space
  if center="$(center_of "$ROW" --on-screen)"; then
    echo "removing the previous $ROW so this run starts from the fixture" >&2
    delete_row "$ROW" || fail "could not remove the previous $ROW"
  fi
  adb_shell am force-stop "$APP"
  echo "importing $ROW through the app's VIEW door" >&2
  import_fixture
}

# --- the readings ----------------------------------------------------------------------------

gfx_reset() { adb_shell dumpsys gfxinfo "$APP" reset >/dev/null 2>&1 || true; }

app_pid() {
  local pid
  pid="$(adb_shell pidof "$APP" | tr -d '\r' | awk '{print $1}')"
  [ -n "$pid" ] || fail "no pid for $APP; the process is gone"
  printf '%s\n' "$pid"
}

# A new process's utime/stime start at zero, so the open reading is the process's whole CPU - the
# launch, the server wait and the settle - rather than only the part after a second snapshot.
zero_baseline() { # zero_baseline <state-dir>
  printf '0 (footprint) S 0 0 0 0 0 0 0 0 0 0 0 0 0\n' >"$1/cpu-before.stat"
  START="$(date +%s.%N)"
}

cpu_before() { # cpu_before <state-dir>
  adb_shell cat "/proc/$(app_pid)/stat" | tr -d '\r' >"$1/cpu-before.stat"
  START="$(date +%s.%N)"
}

cpu_after() { # cpu_after <state-dir>
  END="$(date +%s.%N)"
  adb_shell cat "/proc/$(app_pid)/stat" | tr -d '\r' >"$1/cpu-after.stat"
  awk -v start="$START" -v end="$END" 'BEGIN { printf "%.3f\n", end - start }' >"$1/cpu-elapsed.txt"
  printf '%s\n' "$CLOCK_TICKS" >"$1/cpu-clock-ticks.txt"
}

capture() { # capture <state-dir>
  adb_shell dumpsys meminfo "$APP" >"$1/meminfo.txt"
  adb_shell dumpsys gfxinfo "$APP" >"$1/gfxinfo.txt"
  "${ADB_DEVICE[@]}" exec-out screencap -p >"$1/screen.png"
  dump_ui "$1/ui.xml" || true
  "${ADB_DEVICE[@]}" logcat -d >"$1/logcat.txt" 2>/dev/null || true
  cp "$1/ui.xml" "$WORK/ui.xml" 2>/dev/null || true
}

measure_open() { # measure_open <state-dir>
  mkdir -p "$1"
  # Every reading starts from a cold app, as the journey's pin says.
  adb_shell am force-stop "$APP"
  sleep 1
  gfx_reset
  zero_baseline "$1"
  adb_shell am start -n "$ACTIVITY" >/dev/null
  open_notebook
  sleep "$SETTLE_SECONDS"
  cpu_after "$1"
  capture "$1"
}

measure_scroll() { # measure_scroll <state-dir>
  mkdir -p "$1"
  gfx_reset
  cpu_before "$1"
  for _ in $(seq 1 "$SCROLL_SWIPES"); do
    adb_shell input swipe "$SWIPE_X" "$SWIPE_BOTTOM" "$SWIPE_X" "$SWIPE_TOP" 250 >/dev/null
    sleep 0.25
  done
  cpu_after "$1"
  capture "$1"
}

# The keystrokes are put back after the reading, so the next cycle finds the same sources - and so
# the fixture is not left with a word chopped in half. The save is explicit because autosave's
# debounce is the app's, not the driver's.
restore_keystrokes() { # restore_keystrokes <count>
  local count="$1"
  for _ in $(seq 1 "$count"); do
    adb_shell input keyevent 67 >/dev/null
  done
  tap_label "Save tab: $ROW" >/dev/null 2>&1 || true
  sleep 1
  hide_keyboard
}

measure_typing() { # measure_typing <state-dir> <source-label>
  local dir="$1" typed
  mkdir -p "$dir"
  FOCUS_PROBED=0
  focus_cell "$2" --probe || fail "$2 never took input"
  typed=$((KEYSTROKES + FOCUS_PROBED))
  gfx_reset
  cpu_before "$dir"
  for _ in $(seq 1 "$KEYSTROKES"); do
    adb_shell input text q >/dev/null
  done
  cpu_after "$dir"
  capture "$dir"
  restore_keystrokes "$typed"
}

measure_run() { # measure_run <state-dir> <cycle>
  local dir="$1" token=$((RUN_TOKEN_BASE + $2))
  mkdir -p "$dir"
  focus_cell "$RUN_LABEL" || fail "$RUN_LABEL never took focus"
  # A fresh line whose print is unique to this cycle. The execution prompt restarts with each
  # kernel, so `[1]:` can mean "just ran" or "ran last session"; the token cannot.
  adb_shell input keyevent 123 >/dev/null
  adb_shell input keyevent 66 >/dev/null
  adb_shell "input text 'print($token)'" >/dev/null
  sleep 0.5
  gfx_reset
  cpu_before "$dir"
  adb_shell input keycombination 113 66 >/dev/null
  # The keyboard covers the cell and its output; the run continues without it.
  hide_keyboard
  if ! wait_center "$token" "$RUN_TIMEOUT_SECONDS" --text-view >/dev/null; then
    cpu_after "$dir"
    capture "$dir"
    fail "the run cell never printed $token in ${RUN_TIMEOUT_SECONDS}s"
  fi
  sleep 1
  cpu_after "$dir"
  capture "$dir"
  printf 'output token %s printed\n' "$token" >"$dir/run.txt"
}

measure_idle() { # measure_idle <state-dir> <seconds>
  mkdir -p "$1"
  gfx_reset
  cpu_before "$1"
  sleep "$2"
  cpu_after "$1"
  capture "$1"
}

# --- one cycle -------------------------------------------------------------------------------

run_cycle() { # run_cycle <n>
  local cycle="$OUT/cycle-$1"
  mkdir -p "$cycle"
  "${ADB_DEVICE[@]}" logcat -c >/dev/null 2>&1 || true
  echo "cycle $1: open" >&2
  measure_open "$cycle/01-open"
  echo "cycle $1: scroll" >&2
  measure_scroll "$cycle/02-scroll"
  echo "cycle $1: edit the image cell" >&2
  measure_typing "$cycle/03-edit-image" "$IMAGE_LABEL"
  echo "cycle $1: edit the text cell" >&2
  measure_typing "$cycle/04-edit-text" "$STREAM_LABEL"
  if [ "$TABLET" = 1 ]; then
    echo "cycle $1: run a cell" >&2
    measure_run "$cycle/05-run" "$1"
  else
    echo "cycle $1: run skipped - $MODEL has no kernel" >&2
  fi
  echo "cycle $1: idle" >&2
  measure_idle "$cycle/06-idle" "$IDLE_SECONDS"
}

ensure_fixture
for cycle in $(seq 1 "$CYCLES"); do
  run_cycle "$cycle"
done

python3 "$ROOT/scripts/footprint_notebook_report.py" "$OUT" | tee "$OUT/summary.txt"
echo "evidence: $OUT"
