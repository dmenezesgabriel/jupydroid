#!/usr/bin/env bash
# J3, the long session weighed on one device: ten tabs minted from the launcher's Terminal card, a
# 2,000-line and then a 22,000-line transcript in the top one, rotation to the narrow frame and
# back, home and back, then the tabs closed one at a time. Each state is one directory under
# `cycle-<n>/` holding the platform's own readings - `dumpsys meminfo`, a screenshot, a UI dump and
# the tab labels `read_ui_labels.py` reads from it - and `cycle-<n>/baseline.txt` names the state the
# cycle's round trip starts from.
#
#   ANDROID_SERIAL=<serial> scripts/footprint-long-session-driver.sh <label> [cycles]
#
# **Two panes are required for the ten-tab state**: the app draws both panes only at an Expanded
# window (`PaneDirective.kt`), and a one-pane window hides the bar that mints a second tab. The
# tablet is Expanded in landscape; `scripts/footprint-dev36-long-session-driver.sh` gives the
# emulator a wide frame before calling this driver.
#
# The transcript is typed into a real shell, so it is the tablet's alone: the x86_64 emulator falls
# back to a fake terminal that echoes its input (`ADR-0003`). `TRANSCRIPT=0` skips those states.
#
# A measurement, not a gate. The output stays under the local evidence root and is never committed.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ADB="${ADB:-$(command -v adb 2>/dev/null || true)}"
[ -n "$ADB" ] || ADB="$HOME/Android/Sdk/platform-tools/adb"
APP="com.jupydroid.app"
ACTIVITY="$APP/.MainActivity"
LABEL="${1:-}"
CYCLES="${2:-3}"
TABS="${TABS:-10}"
SETTLE_SECONDS="${SETTLE_SECONDS:-10}"
OPEN_TIMEOUT_SECONDS="${OPEN_TIMEOUT_SECONDS:-60}"
OPEN_SETTLE_SECONDS="${OPEN_SETTLE_SECONDS:-2}"
ROTATE_SECONDS="${ROTATE_SECONDS:-5}"
PANEL_SETTLE_SECONDS="${PANEL_SETTLE_SECONDS:-5}"
TRANSCRIPT_SETTLE_SECONDS="${TRANSCRIPT_SETTLE_SECONDS:-20}"

[ -n "$LABEL" ] || { echo "usage: $0 <label> [cycles]" >&2; exit 2; }
[[ "$CYCLES" =~ ^[1-9][0-9]*$ ]] || { echo "cycles must be a positive integer, got '$CYCLES'" >&2; exit 2; }
[[ "$TABS" =~ ^[1-9][0-9]*$ ]] || { echo "TABS must be a positive integer, got '$TABS'" >&2; exit 2; }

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
TRANSCRIPT="${TRANSCRIPT:-$TABLET}"
[[ "$TRANSCRIPT" =~ ^[01]$ ]] || { echo "TRANSCRIPT must be 0 or 1, got '$TRANSCRIPT'" >&2; exit 2; }

OUT="${EVIDENCE_ROOT:-$ROOT/evidence/footprint}/long-session-$SERIAL-$LABEL"
WORK="$OUT/.work"
mkdir -p "$OUT" "$WORK"

# shellcheck source=scripts/footprint-ui.sh
. "$ROOT/scripts/footprint-ui.sh"

# shellcheck source=scripts/footprint-space.sh
. "$ROOT/scripts/footprint-space.sh"

{
  echo "serial=$SERIAL"
  adb_shell getprop ro.product.model
  adb_shell getprop ro.product.cpu.abi
  adb_shell getprop ro.build.version.sdk
  adb_shell getprop ro.build.type
  echo "tablet=$TABLET"
  echo "transcript=$TRANSCRIPT"
} | tr -d '\r' >"$OUT/device.txt"
adb_shell wm size | tr -d '\r' >"$OUT/wm-size.txt"
adb_shell wm density | tr -d '\r' >"$OUT/wm-density.txt"
adb_shell dumpsys display |
  sed -n 's/.*logicalFrame=Rect(0, 0 - \([0-9]*\), \([0-9]*\)).*/\1x\2/p' | head -1 |
  tr -d '\r' >"$OUT/logical-frame.txt"

PRIOR_AUTO_ROTATION="$(adb_shell settings get system accelerometer_rotation | tr -d '\r')"
PRIOR_ROTATION="$(adb_shell settings get system user_rotation | tr -d '\r')"

# shellcheck disable=SC2329 # called from the caller's EXIT trap
restore_rotation() {
  if [ -n "$PRIOR_AUTO_ROTATION" ]; then
    adb_shell settings put system accelerometer_rotation "$PRIOR_AUTO_ROTATION" >/dev/null 2>&1 || true
  fi
  if [ -n "$PRIOR_ROTATION" ]; then
    adb_shell settings put system user_rotation "$PRIOR_ROTATION" >/dev/null 2>&1 || true
  fi
}
trap restore_rotation EXIT

# --- the device -------------------------------------------------------------------------------

rotate_to() { # rotate_to <0=narrow/portrait|1=wide/landscape>
  adb_shell settings put system accelerometer_rotation 0
  adb_shell settings put system user_rotation "$1"
  sleep "$ROTATE_SECONDS"
}

app_pid() {
  local pid
  pid="$(adb_shell pidof "$APP" | tr -d '\r' | awk '{print $1}')"
  [ -n "$pid" ] || fail "no pid for $APP; the process is gone"
  printf '%s\n' "$pid"
}

keyboard_shown() { adb_shell dumpsys input_method | grep -q 'mInputShown=true'; }

# A rotation's old activity is torn down a beat after the new one draws, and the keyboard's inset
# can hold it a little longer; the state is the settled window, so the reading waits for one
# activity rather than catching the teardown. A timeout is not fatal - the state records the count
# it found, which is the reading a retention question asks for.
wait_single_activity() {
  local waited=0
  while [ "$waited" -lt 20 ]; do
    if adb_shell dumpsys meminfo "$APP" | grep -qE 'Activities:[[:space:]]+1([[:space:]]|$)'; then
      return 0
    fi
    sleep 2
    waited=$((waited + 2))
  done
  echo "the activity count did not settle to 1 in 20s" >&2
  return 1
}

# The terminal's field keeps focus while the IME covers half the screen; Back is what a person
# presses to see the transcript the capture is for. Only sent while the IME is actually up - with
# it down, Back pops the document the measurement is about.
hide_keyboard() {
  keyboard_shown || return 0
  adb_shell input keyevent 4 >/dev/null
  for _ in 1 2 3 4 5; do
    keyboard_shown || return 0
    sleep 1
  done
  fail "the IME stayed up after Back"
}

# --- the launcher and the terminal --------------------------------------------------------------

show_launcher() {
  hide_keyboard
  tap_label "New Launcher" --on-screen || fail "the rail's New Launcher was not found"
  wait_center "launcher-card-NEW_TERMINAL" 20 --id --on-screen >/dev/null ||
    fail "the launcher's Terminal card never appeared"
}

open_terminal() {
  show_launcher
  # By resource id, not by the word "Terminal": the fake gateway titles its tab "Terminal 1", so a
  # label match would activate that tab instead of the card that mints a new one.
  tap_label "launcher-card-NEW_TERMINAL" --id --on-screen || fail "the launcher's Terminal card did not take the tap"
  wait_center "Terminal input" "$OPEN_TIMEOUT_SECONDS" >/dev/null || fail "the terminal never composed"
  # The field is invisible and covers the terminal; tapping it is what a person does to give the
  # shell focus, and it settles the screen the capture is for before any typing.
  tap_label "Terminal input" --on-screen || fail "the terminal input was not tappable"
  sleep "$OPEN_SETTLE_SECONDS"
  hide_keyboard
}

close_active_tab() {
  local center
  # The strip is a plain Row: the active tab is the last one it composed, and a tap on the close
  # node is the close itself - never a tap near the tab's centre, which a minimum-width tab hands
  # to the close button (GAP-210).
  center="$(center_of "Close tab:" --on-screen --last)" || fail "no tab strip held a close button"
  tap_center "$center"
}

capture() { # capture <state-dir>
  mkdir -p "$1"
  app_pid >/dev/null
  adb_shell dumpsys meminfo "$APP" >"$1/meminfo.txt"
  "${ADB_DEVICE[@]}" exec-out screencap -p >"$1/screen.png"
  if dump_ui "$1/ui.xml"; then
    python3 "$ROOT/scripts/read_ui_labels.py" "$1/ui.xml" "Tab: " >"$1/tabs.txt" || true
    cp "$1/ui.xml" "$WORK/ui.xml"
  fi
}

# --- the readings -----------------------------------------------------------------------------

measure_cold() { # measure_cold <state-dir>
  local dir="$1"
  mkdir -p "$dir"
  adb_shell am force-stop "$APP"
  sleep 1
  rotate_to 1
  adb_shell am start -W -S -n "$ACTIVITY" >"$dir/am-start.txt"
  sleep "$SETTLE_SECONDS"
  capture "$dir"
}

measure_workspace() { # measure_workspace <state-dir>
  mkdir -p "$1"
  open_space
  sleep "$SETTLE_SECONDS"
  capture "$1"
}

measure_open() { # measure_open <state-dir>
  mkdir -p "$1"
  open_terminal
  capture "$1"
}

measure_transcript() { # measure_transcript <state-dir> <input-text-command>
  local dir="$1" command="$2"
  mkdir -p "$dir"
  hide_keyboard
  tap_label "Terminal input" --on-screen || fail "the terminal input was not tappable"
  sleep 0.5
  adb_shell "input text '$command'"
  adb_shell input keyevent 66
  # The terminal's per-row text is not in the a11y tree on this device (`cross-cutting.md` §8.6),
  # so no wait can see the shell finish; the command's last line is checked in the screenshot the
  # capture keeps, and the settle is generous for 22,000 rows.
  sleep "$TRANSCRIPT_SETTLE_SECONDS"
  hide_keyboard
  capture "$dir"
}

measure_rotate() { # measure_rotate <state-dir> <0|1>
  mkdir -p "$1"
  hide_keyboard
  rotate_to "$2"
  sleep "$SETTLE_SECONDS"
  # The relaunch's terminal field asks for focus again, so the IME is back over the frame the
  # capture is for; hide it once the activity has settled, not only before the turn. The old
  # activity is retained while that IME is up, so the beat after hiding is part of the state.
  hide_keyboard
  sleep 3
  wait_single_activity || true
  capture "$1"
}

measure_background() { # measure_background <state-dir>
  mkdir -p "$1"
  hide_keyboard
  adb_shell input keyevent KEYCODE_HOME
  sleep "$SETTLE_SECONDS"
  capture "$1"
}

measure_foreground() { # measure_foreground <state-dir>
  mkdir -p "$1"
  adb_shell am start -n "$ACTIVITY" >/dev/null
  sleep "$SETTLE_SECONDS"
  hide_keyboard
  sleep 3
  wait_single_activity || true
  capture "$1"
}

measure_close() { # measure_close <state-dir>
  mkdir -p "$1"
  close_active_tab
  # The revealed terminal's field asks for focus, so the close would otherwise be captured under
  # the IME; the state is the closed tab, not the keyboard. The second pass catches a focus that
  # lands after the first check.
  sleep 1
  hide_keyboard
  sleep 1
  hide_keyboard
  capture "$1"
}

measure_closed() { # measure_closed <state-dir>
  mkdir -p "$1"
  sleep "$SETTLE_SECONDS"
  capture "$1"
}

capture_panel() { # capture_panel <dir> - what the server still holds after the tabs closed
  local dir="$1"
  mkdir -p "$dir"
  hide_keyboard
  tap_label "Sessions and Tabs" --on-screen || fail "the rail's Sessions and Tabs was not found"
  sleep "$PANEL_SETTLE_SECONDS"
  "${ADB_DEVICE[@]}" exec-out screencap -p >"$dir/screen.png"
  if dump_ui "$dir/ui.xml"; then
    python3 "$ROOT/scripts/read_ui_labels.py" "$dir/ui.xml" "Shut Down: terminals/" >"$dir/terminals.txt" || true
  fi
}

# --- one cycle --------------------------------------------------------------------------------

run_cycle() { # run_cycle <n>
  local cycle="$OUT/cycle-$1" tab
  mkdir -p "$cycle"
  adb_shell logcat -c >/dev/null 2>&1 || true
  echo "cycle $1: cold" >&2
  measure_cold "$cycle/01-cold"
  echo "cycle $1: workspace" >&2
  measure_workspace "$cycle/02-workspace"
  printf '02-workspace\n' >"$cycle/baseline.txt"
  for tab in $(seq 1 "$TABS"); do
    echo "cycle $1: open $tab" >&2
    measure_open "$cycle/$(printf '03-open-%02d' "$tab")"
  done
  if [ "$TRANSCRIPT" = 1 ]; then
    echo "cycle $1: transcript 2k" >&2
    # shellcheck disable=SC2016 # `$((6*7))` is typed into the device's shell, not expanded here
    measure_transcript "$cycle/13-transcript-2k" 'seq%s1%s2000%s&&%secho%sDONE$((6*7))'
    echo "cycle $1: transcript 22k" >&2
    # shellcheck disable=SC2016 # `$((6*8))` is typed into the device's shell, not expanded here
    measure_transcript "$cycle/14-transcript-22k" 'seq%s2001%s22000%s&&%secho%sDONE$((6*8))'
  fi
  echo "cycle $1: narrow" >&2
  measure_rotate "$cycle/15-narrow" 0
  echo "cycle $1: wide" >&2
  measure_rotate "$cycle/16-wide" 1
  echo "cycle $1: background" >&2
  measure_background "$cycle/17-background"
  echo "cycle $1: foreground" >&2
  measure_foreground "$cycle/18-foreground"
  for tab in $(seq 1 "$TABS"); do
    echo "cycle $1: close $tab" >&2
    measure_close "$cycle/$(printf '19-close-%02d' "$tab")"
  done
  echo "cycle $1: closed" >&2
  measure_closed "$cycle/29-closed"
  capture_panel "$OUT/panel-cycle-$1"
}

for cycle in $(seq 1 "$CYCLES"); do
  run_cycle "$cycle"
done

python3 "$ROOT/scripts/footprint_long_session_report.py" "$OUT" | tee "$OUT/summary.txt"
echo "evidence: $OUT"
