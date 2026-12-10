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

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

EVIDENCE="${EVIDENCE_ROOT:-$ROOT/evidence/jd-157-t3}/${1:-run}"
FLOWS="$ROOT/.maestro"
APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
ASSERTIONS="$EVIDENCE/assertions.txt"

fail() {
  echo "$1" >&2
  exit 1
}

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
mkdir -p "$EVIDENCE"
: >"$ASSERTIONS"
"${DEVICE_ADB[@]}" install -r "$APK" 2>&1 | tr -d '\r' >"$EVIDENCE/install.txt"

reset_notebooks

echo "=== 1. the pitch, drawn by the terminal ==="
run_flow "$FLOWS/opencode-splash-cells-part1-pitch.yaml" "$EVIDENCE"
capture_hierarchy 00-pitch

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
