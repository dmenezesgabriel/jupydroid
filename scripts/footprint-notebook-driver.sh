#!/usr/bin/env bash
# J2, the notebook path weighed on one device: open a fixture notebook with stored outputs, scroll
# it, edit its image cell and its text cell, run a cell (the tablet only), then idle. Each state is
# one directory under `cycle-<n>/` holding the platform's own readings - `dumpsys meminfo`,
# `dumpsys gfxinfo`, two `/proc/<pid>/stat` snapshots and the interval between them - beside a
# screenshot, a UI dump and the logcat.
#
#   ANDROID_SERIAL=<serial> scripts/footprint-notebook-driver.sh <label> [cycles]
#   ANDROID_SERIAL=<serial> FOOTPRINT_TRACE=1 KEYSTROKES=10 scripts/footprint-notebook-driver.sh <label> 1
#   ANDROID_SERIAL=<serial> FOOTPRINT_PROFILE_SCROLL=1 scripts/footprint-notebook-driver.sh <label> 1
#
# `FOOTPRINT_TRACE=1` keeps each typing state's own frame trace (`typing.atrace`, `atrace gfx view`
# over the burst) beside its CPU reading; tracing perturbs the reading, so the numbers cited come
# from an untraced run and the trace answers where the time went. `FOOTPRINT_PROFILE_SCROLL=1` keeps
# the same kind of answer for the scroll: a `simpleperf` sample of the app across the swipes, by
# symbol and by the app's own inclusive frames (`02-scroll/profile.txt`); `--app` needs a debuggable
# install, and the reading cited still comes from an untraced, unprofiled run.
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
# NOT A SUITE FLOW: it needs a required positional argument that names its mode or evidence.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/device-reads.sh
. "$ROOT/scripts/device-reads.sh"
# shellcheck source=scripts/reporting-helpers.sh
. "$ROOT/scripts/reporting-helpers.sh"
# shellcheck source=scripts/device-evidence.sh
. "$ROOT/scripts/device-evidence.sh"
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
PROFILE_SCROLL="${FOOTPRINT_PROFILE_SCROLL:-0}"
PROFILE_SECONDS="${PROFILE_SECONDS:-8}"
PROFILE_SAMPLE=/data/local/tmp/jupydroid-scroll.data
PROFILE_PID=0

[ -n "$LABEL" ] || { echo "usage: $0 <label> [cycles]" >&2; exit 2; }
[[ "$CYCLES" =~ ^[1-9][0-9]*$ ]] || { echo "cycles must be a positive integer, got '$CYCLES'" >&2; exit 2; }

ADB_DEVICE=("$ADB")
[ -z "${ANDROID_SERIAL:-}" ] || ADB_DEVICE+=(-s "$ANDROID_SERIAL")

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

# --- the node readers, shared with the other footprint drivers -------------------------------

# shellcheck source=scripts/footprint-ui.sh
. "$ROOT/scripts/footprint-ui.sh"

# --- the Spaces home, shared with the other footprint drivers ---------------------------------

# shellcheck source=scripts/footprint-space.sh
. "$ROOT/scripts/footprint-space.sh"

# --- the fixture import, shared with the other footprint drivers ------------------------------

# shellcheck source=scripts/footprint-notebook.sh
. "$ROOT/scripts/footprint-notebook.sh"

# The emulator's debug build is seeded through `run-as` by footprint-dev36-notebook-driver.sh;
# importing through the VIEW door is the tablet's path, because its release is not debuggable.
ensure_fixture() {
  [ "$TABLET" = 1 ] || return 0
  refresh_fixture "$FIXTURE" "$ROW"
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

# --- the readings ----------------------------------------------------------------------------

gfx_reset() { adb_shell dumpsys gfxinfo "$APP" reset >/dev/null 2>&1 || true; }

# A new process's utime/stime start at zero, so the open reading is the process's whole CPU - the
# launch, the server wait and the settle - rather than only the part after a second snapshot.
zero_baseline() { # zero_baseline <state-dir>
  printf '0 (footprint) S 0 0 0 0 0 0 0 0 0 0 0 0 0\n' >"$1/cpu-before.stat"
  START="$(date +%s.%N)"
}

cpu_before() { # cpu_before <state-dir>
  adb_shell cat "/proc/$(require_app_pid)/stat" | tr -d '\r' >"$1/cpu-before.stat"
  START="$(date +%s.%N)"
}

cpu_after() { # cpu_after <state-dir>
  END="$(date +%s.%N)"
  adb_shell cat "/proc/$(require_app_pid)/stat" | tr -d '\r' >"$1/cpu-after.stat"
  awk -v start="$START" -v end="$END" 'BEGIN { printf "%.3f\n", end - start }' >"$1/cpu-elapsed.txt"
  printf '%s\n' "$CLOCK_TICKS" >"$1/cpu-clock-ticks.txt"
}

capture_notebook_state() { # capture_notebook_state <state-dir>
  adb_shell dumpsys meminfo "$APP" >"$1/meminfo.txt"
  adb_shell dumpsys gfxinfo "$APP" >"$1/gfxinfo.txt"
  capture_screenshot "$1/screen.png"
  dump_hierarchy "$1/ui.xml" || true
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
  open_notebook "$ROW"
  sleep "$SETTLE_SECONDS"
  cpu_after "$1"
  capture_notebook_state "$1"
}

measure_scroll() { # measure_scroll <state-dir>
  mkdir -p "$1"
  gfx_reset
  cpu_before "$1"
  profile_scroll_start
  for _ in $(seq 1 "$SCROLL_SWIPES"); do
    adb_shell input swipe "$SWIPE_X" "$SWIPE_BOTTOM" "$SWIPE_X" "$SWIPE_TOP" 250 >/dev/null
    sleep 0.25
  done
  cpu_after "$1"
  profile_scroll_stop "$1"
  capture_notebook_state "$1"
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

# The burst's own frame trace, when asked for - one atrace file beside the CPU reading it explains.
# Tracing perturbs what is being measured, so it is off unless FOOTPRINT_TRACE=1, and a traced run is
# evidence for *where* the time went; the numbers come from an untraced one.
trace_start() {
  [ "${FOOTPRINT_TRACE:-0}" = 1 ] || return 0
  adb_shell "atrace --async_start -b 16384 -a $APP gfx view" >/dev/null
}
trace_stop() { # trace_stop <state-dir>
  [ "${FOOTPRINT_TRACE:-0}" = 1 ] || return 0
  adb_shell "atrace --async_stop" >"$1/typing.atrace"
}

# Where the scroll's CPU goes, when asked for: a simpleperf sample of the app across the same
# swipes, reported by symbol and by the app's own inclusive frames. `--app` attaches through
# run-as, so it needs a debuggable install; sampling perturbs the reading it runs beside, so it is
# off unless FOOTPRINT_PROFILE_SCROLL=1 and the numbers cited come from an untraced run.
profile_scroll_start() {
  [ "$PROFILE_SCROLL" = 1 ] || return 0
  adb_shell run-as "$APP" true >/dev/null 2>&1 ||
    fail "FOOTPRINT_PROFILE_SCROLL=1 needs a debuggable $APP; simpleperf --app attaches through run-as"
  # One fixed name on the device, so a run replaces the last sample.
  adb_shell "simpleperf record --app $APP --duration $PROFILE_SECONDS -f 1000 -g -o $PROFILE_SAMPLE" \
    >/dev/null 2>&1 &
  PROFILE_PID=$!
  sleep 0.5
}

profile_scroll_stop() { # profile_scroll_stop <state-dir>
  [ "$PROFILE_SCROLL" = 1 ] || return 0
  wait "$PROFILE_PID" || true
  adb_shell test -s "$PROFILE_SAMPLE" ||
    fail "simpleperf wrote no sample at $PROFILE_SAMPLE; the profile would be empty"
  {
    echo "== by symbol, self"
    adb_shell "simpleperf report -i $PROFILE_SAMPLE --sort symbol -n --percent-limit 0.5"
    echo "== decode frames, inclusive"
    adb_shell "simpleperf report -i $PROFILE_SAMPLE --children --sort symbol --percent-limit 0.5" |
      grep -E "com\.jupydroid|decode|Decode|Bitmap|Sk" || echo "(no matching frame at or above 0.5%)"
  } >"$1/profile.txt" 2>&1
}

measure_typing() { # measure_typing <state-dir> <source-label>
  local dir="$1" typed
  mkdir -p "$dir"
  FOCUS_PROBED=0
  focus_cell "$2" --probe || fail "$2 never took input"
  typed=$((KEYSTROKES + FOCUS_PROBED))
  gfx_reset
  trace_start
  cpu_before "$dir"
  for _ in $(seq 1 "$KEYSTROKES"); do
    adb_shell input text q >/dev/null
  done
  cpu_after "$dir"
  trace_stop "$dir"
  capture_notebook_state "$dir"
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
    capture_notebook_state "$dir"
    fail "the run cell never printed $token in ${RUN_TIMEOUT_SECONDS}s"
  fi
  sleep 1
  cpu_after "$dir"
  capture_notebook_state "$dir"
  printf 'output token %s printed\n' "$token" >"$dir/run.txt"
}

measure_idle() { # measure_idle <state-dir> <seconds>
  mkdir -p "$1"
  gfx_reset
  cpu_before "$1"
  sleep "$2"
  cpu_after "$1"
  capture_notebook_state "$1"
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
