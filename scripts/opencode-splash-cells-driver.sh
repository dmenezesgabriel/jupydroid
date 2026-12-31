#!/usr/bin/env bash
# opencode 1.19.3's splash on the tablet, at the size the report captured it, and the two facts the
# run scale promises about it (ADR-0219): adjacent block cells step at the terminal's own cell
# pitch, and a block's ink stays inside the cell it was measured for.
#
#   nice -n 10 timeout 1800 scripts/opencode-splash-cells-driver.sh [evidence subdirectory]
#
# Three flows drive the real app: a calibration line of identical glyphs (the pitch, drawn by the
# terminal on the same device and font), then `opencode`, then a question. A UI dump is taken of
# each frame's moment and `scripts/read_terminal_block_seams.py` measures the splash.
#
# TABLET ONLY (SM-X216B): only arm64 ships a rootfs (ADR-0003), and opencode's musl build is arm64.
# The app must be built first: `./gradlew :app:assembleDebug`. Installed in place (`adb install -r`),
# so every sign-in in the app's other Spaces survives.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/reporting-helpers.sh
. "$ROOT/scripts/reporting-helpers.sh"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"
# shellcheck source=scripts/rotation-reads.sh
. "$ROOT/scripts/rotation-reads.sh"   # sets "adb" and `rotate_to`

EVIDENCE="${EVIDENCE_ROOT:-$ROOT/evidence/jd-157-t3}/${1:-run}"
FLOWS="$ROOT/.maestro"
APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
ASSERTIONS="$EVIDENCE/assertions.txt"


capture_hierarchy() { # capture_hierarchy <label>
  local label="$1"
  "${DEVICE_ADB[@]}" shell uiautomator dump "/sdcard/jd-157-t3.xml" >/dev/null 2>&1 || true
  "${DEVICE_ADB[@]}" pull "/sdcard/jd-157-t3.xml" "$EVIDENCE/$label.xml" >/dev/null 2>&1 || true
  "${DEVICE_ADB[@]}" shell rm -f "/sdcard/jd-157-t3.xml" >/dev/null 2>&1 || true
}

measure() { # measure <label> <frame> <frame dump> <calibration frame>
  local label="$1"
  python3 "$ROOT/scripts/read_terminal_block_seams.py" \
    --frame "$EVIDENCE/$2" --dump "$EVIDENCE/$3" --calibration "$EVIDENCE/$4" |
    tee "$EVIDENCE/measure-$label.txt"
}

value() { # value <measure file> <key>
  sed -n "s/^$2=//p" "$EVIDENCE/measure-$1.txt" | sed -n 1p
}

expect_within() { # expect_within <label> <key> <target> <tolerance>
  local label="$1" key="$2" target="$3" tolerance="$4" actual
  actual="$(value "$label" "$key")"
  if awk -v a="$actual" -v t="$target" -v d="$tolerance" 'BEGIN { exit (a - t <= d && t - a <= d) ? 0 : 1 }'; then
    echo "PASS $label: $key is $actual, within $tolerance of $target" >>"$ASSERTIONS"
  else
    echo "FAIL $label: $key is $actual, expected within $tolerance of $target" >>"$ASSERTIONS"
    FAILURES=$((FAILURES + 1))
  fi
}

expect_zero() { # expect_zero <label> <key>
  local label="$1" key="$2" actual
  actual="$(value "$label" "$key")"
  if [ "$actual" = "0" ]; then
    echo "PASS $label: $key is 0" >>"$ASSERTIONS"
  else
    echo "FAIL $label: $key is $actual, expected 0" >>"$ASSERTIONS"
    FAILURES=$((FAILURES + 1))
  fi
}

FAILURES=0

MODEL="$("$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B | SM-X216B) ;;
  *) fail "refused: this driver must run on the tablet (SM-X216B); this is '$MODEL'" ;;
esac
[ -f "$APK" ] || fail "no APK at $APK: build it with ./gradlew :app:assembleDebug"

mapfile -t DEVICE_ADB < <(device_adb)
require_installed_app
require_unlocked_device

# The window's width decides the shell's panes, and the terminal's grid is measured from the
# container: the tablet in portrait is 800dp, one pane, and owes the splash its own run
# (docs/architecture/cross-cutting.md §8.6). `ROTATION=0` locks the window to portrait for the run;
# unset leaves the device as it is. Every setting this driver could touch is read before the first
# write and put back on exit, whichever path the run takes.
setting() { "${DEVICE_ADB[@]}" shell settings get system "$1" | tr -d '\r'; }
restore_setting() { # restore_setting <name> <value as read>
  case "$2" in
    null | "") return 0 ;;
  esac
  "${DEVICE_ADB[@]}" shell settings put system "$1" "$2" || true
}
SAVED_USER_ROTATION="$(setting user_rotation)"
SAVED_ACCELEROMETER_ROTATION="$(setting accelerometer_rotation)"
SAVED_FONT_SCALE="$(setting font_scale)"
restore_device_settings() {
  restore_setting user_rotation "$SAVED_USER_ROTATION"
  restore_setting accelerometer_rotation "$SAVED_ACCELEROMETER_ROTATION"
  restore_setting font_scale "$SAVED_FONT_SCALE"
}
trap restore_device_settings EXIT
mkdir -p "$EVIDENCE"
{
  echo "user_rotation $SAVED_USER_ROTATION"
  echo "accelerometer_rotation $SAVED_ACCELEROMETER_ROTATION"
  echo "font_scale $SAVED_FONT_SCALE"
} >"$EVIDENCE/settings-before.txt"
if [ -n "${ROTATION:-}" ]; then
  rotate_to "$ROTATION"
fi
: >"$ASSERTIONS"
"${DEVICE_ADB[@]}" install --no-incremental -r "$APK" 2>&1 | tr -d '\r' >"$EVIDENCE/install.txt"

reset_notebooks

echo "=== 1. the pitch, drawn by the terminal ==="
run_flow "$FLOWS/opencode-splash-cells-part1-pitch.yaml" "$EVIDENCE"
capture_hierarchy 00-grid

# The pty's own `TIOCGWINSZ` answer, written by part 1 after the keyboard closed. `stty size`
# reports this rootfs's fixed `25 80` rather than the live ioctl
# (docs/research/closed-questions.md CLOSED-006), so the grid is read through
# `os.get_terminal_size` and stated here, not derived from the canvas.
GRID="$("${DEVICE_ADB[@]}" shell "run-as $APP cat \"$NOTEBOOK_DIR/splash-grid.txt\" 2>/dev/null" | tr -d '\r\n')"
[ -n "$GRID" ] || fail "part 1 wrote no grid report at $NOTEBOOK_DIR/splash-grid.txt"
echo "grid (cols rows): $GRID" | tee "$EVIDENCE/grid.txt"

echo "=== 2. opencode's splash at the full grid ==="
run_flow "$FLOWS/opencode-splash-cells-part2-splash.yaml" "$EVIDENCE"
capture_hierarchy 01-splash

echo "=== 3. the same opencode asked a question ==="
run_flow "$FLOWS/opencode-splash-cells-part3-ask.yaml" "$EVIDENCE"
capture_hierarchy 02-working

measure splash 01-splash.png 01-splash.xml 00-pitch.png
measure working 02-working.png 02-working.xml 00-pitch.png

expect_within splash pitch_px 15 10
expect_within splash block_step_px "$(value splash pitch_px)" 1.0
expect_zero splash crossing_runs

{
  echo "== assertions =="
  cat "$ASSERTIONS"
  echo "== exit: $FAILURES failing =="
} | tee "$EVIDENCE/summary.txt"

[ "$FAILURES" -eq 0 ] || fail "$FAILURES assertion(s) failed; see $EVIDENCE/summary.txt"
echo "all assertions passed"
