#!/usr/bin/env bash
# The app's cold launch, weighed on one device: `am start -W` per run, then `dumpsys meminfo`,
# `dumpsys diskstats`, a screenshot and a UI dump at the settle. `footprint_cold_path_report.py`
# reads the run directories into one table; `cold_path_report.py` reads the captured logcat into
# the stage split behind the same launch.
#
#   ANDROID_SERIAL=<serial> scripts/footprint-cold-path-driver.sh <label> [runs]
#
# The tablet runs the installed release; dev36 runs the debug build. The driver never clears the
# package: the tablet's Space data is the user's, and a cold launch is a force-stop, not a wipe.
#
# A measurement, not a gate. The output stays under the local evidence root and is never committed.
# NOT A SUITE FLOW: it needs a required positional argument that names its mode or evidence.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ADB="${ADB:-$(command -v adb 2> /dev/null || true)}"
[ -n "$ADB" ] || ADB="$HOME/Android/Sdk/platform-tools/adb"
APP="com.jupydroid.app"
ACTIVITY="$APP/.MainActivity"
LABEL="${1:-}"
RUNS="${2:-5}"
SETTLE_SECONDS="${SETTLE_SECONDS:-10}"

[ -n "$LABEL" ] || { echo "usage: $0 <label> [runs]" >&2; exit 2; }
[[ "$RUNS" =~ ^[1-9][0-9]*$ ]] || { echo "runs must be a positive integer, got '$RUNS'" >&2; exit 2; }

ADB_DEVICE=("$ADB")
[ -z "${ANDROID_SERIAL:-}" ] || ADB_DEVICE+=(-s "$ANDROID_SERIAL")
SERIAL="$("${ADB_DEVICE[@]}" get-serialno | tr -d '\r')"
OUT="${EVIDENCE_ROOT:-$ROOT/evidence/footprint}/cold-path-$SERIAL-$LABEL"
mkdir -p "$OUT"

APP_PATH="$("${ADB_DEVICE[@]}" shell pm path "$APP" | sed -n '1s/^package://p' | tr -d '\r')"
[ -n "$APP_PATH" ] || { echo "$APP is not installed on $SERIAL; expected a package path from pm" >&2; exit 1; }

{
  echo "serial=$SERIAL"
  "${ADB_DEVICE[@]}" shell getprop ro.product.model
  "${ADB_DEVICE[@]}" shell getprop ro.product.cpu.abi
  "${ADB_DEVICE[@]}" shell getprop ro.build.version.sdk
  "${ADB_DEVICE[@]}" shell getprop ro.build.type
} | tr -d '\r' > "$OUT/device.txt"
"${ADB_DEVICE[@]}" shell wm size | tr -d '\r' > "$OUT/wm-size.txt"
"${ADB_DEVICE[@]}" shell wm density | tr -d '\r' > "$OUT/wm-density.txt"
"${ADB_DEVICE[@]}" shell free -m | tr -d '\r' > "$OUT/free.txt"
"${ADB_DEVICE[@]}" shell dumpsys diskstats > "$OUT/diskstats-before.txt"
echo "$APP_PATH" > "$OUT/apk-path.txt"

for run in $(seq 1 "$RUNS"); do
  RUN_DIR="$OUT/run-$run"
  mkdir -p "$RUN_DIR"
  "${ADB_DEVICE[@]}" shell am force-stop "$APP"
  sleep 1
  "${ADB_DEVICE[@]}" logcat -c
  "${ADB_DEVICE[@]}" shell am start -W -S -n "$ACTIVITY" > "$RUN_DIR/am-start.txt"
  sleep "$SETTLE_SECONDS"
  "${ADB_DEVICE[@]}" shell dumpsys meminfo "$APP" > "$RUN_DIR/meminfo.txt"
  "${ADB_DEVICE[@]}" exec-out screencap -p > "$RUN_DIR/screen.png"
  "${ADB_DEVICE[@]}" shell uiautomator dump /sdcard/footprint-ui.xml > /dev/null
  "${ADB_DEVICE[@]}" shell cat /sdcard/footprint-ui.xml > "$RUN_DIR/ui.xml"
  "${ADB_DEVICE[@]}" logcat -d > "$RUN_DIR/logcat.txt"
  "${ADB_DEVICE[@]}" shell dumpsys diskstats > "$RUN_DIR/diskstats.txt"
  "${ADB_DEVICE[@]}" shell stat -c '%s' "$APP_PATH" | tr -d '\r' > "$RUN_DIR/apk-bytes.txt"
done

python3 "$ROOT/scripts/footprint_cold_path_report.py" "$OUT" | tee "$OUT/summary.txt"
python3 "$ROOT/scripts/cold_path_report.py" "$OUT"/run-*/logcat.txt > "$OUT/stages.txt"
echo "evidence: $OUT"
