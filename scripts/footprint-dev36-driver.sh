#!/usr/bin/env bash
# Boots the x86_64 emulator cold, installs the debug APK, runs the cold-path measurement on it and
# stops the emulator. The guest has no arm64 Space, so this measures the UI path only; a cell run
# remains the tablet's.
#
#   devjob scripts/footprint-dev36-driver.sh <label> [runs]
#
# Run it through `devjob`: it starts the emulator, and the job is what kills what a boot leaves
# behind. The APK is the one `:app:assembleDebug` last built; this driver installs, never builds.
#
# A measurement, not a gate. The output stays under the local evidence root and is never committed.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
ADB="${ADB:-$(command -v adb 2> /dev/null || true)}"
[ -n "$ADB" ] || ADB="$HOME/Android/Sdk/platform-tools/adb"
EMULATOR="${EMULATOR:-$HOME/Android/Sdk/emulator/emulator}"
APP="com.jupydroid.app"
SERIAL="${DEV36_SERIAL:-emulator-5554}"
AVD_NAME="${AVD_NAME:-dev36}"
APK="${APK:-$ROOT/app/build/outputs/apk/debug/app-debug.apk}"
BOOT_TIMEOUT_SECONDS=300
LABEL="${1:-}"
RUNS="${2:-5}"

[ -n "$LABEL" ] || { echo "usage: $0 <label> [runs]" >&2; exit 2; }
[[ "$RUNS" =~ ^[1-9][0-9]*$ ]] || { echo "runs must be a positive integer, got '$RUNS'" >&2; exit 2; }
[ -f "$APK" ] || { echo "no debug APK at $APK; build it with ./gradlew :app:assembleDebug" >&2; exit 1; }
"$ADB" devices | grep -q "^${SERIAL}[[:space:]]" && { echo "$SERIAL is already up; stop it first" >&2; exit 1; }

OUT="${EVIDENCE_ROOT:-$ROOT/evidence/footprint}/dev36-$LABEL"
mkdir -p "$OUT"

# shellcheck disable=SC2329 # invoked by the EXIT trap below
stop_emulator() {
  "$ADB" -s "$SERIAL" emu kill > /dev/null 2>&1 || true
  [ -z "${EMULATOR_PID:-}" ] || wait "$EMULATOR_PID" 2> /dev/null || true
}
trap stop_emulator EXIT

wait_for_boot() {
  local waited=0
  "$ADB" -s "$SERIAL" wait-for-device
  until [ "$("$ADB" -s "$SERIAL" shell getprop sys.boot_completed 2> /dev/null | tr -d '\r')" = "1" ]; do
    [ "$waited" -lt "$BOOT_TIMEOUT_SECONDS" ] || { echo "no boot_completed in ${BOOT_TIMEOUT_SECONDS}s" >&2; return 1; }
    sleep 2
    waited=$((waited + 2))
  done
}

"$EMULATOR" -avd "$AVD_NAME" -no-window -no-audio -no-snapshot -gpu swiftshader_indirect \
  > "$OUT/emulator.log" 2>&1 &
EMULATOR_PID=$!
wait_for_boot

# A `wm size` override survives the session that set it; the window the run reports has to be the
# one the emulator was left with.
"$ADB" -s "$SERIAL" shell wm size reset > /dev/null
"$ADB" -s "$SERIAL" shell wm density reset > /dev/null
python3 "$ROOT/scripts/clear_system_anr.py" --serial "$SERIAL" --app "$APP" --adb "$ADB" \
  || { echo "a system dialog holds the emulator and could not be cleared" >&2; exit 1; }

"$ADB" -s "$SERIAL" uninstall "$APP" > /dev/null 2>&1 || true
"$ADB" -s "$SERIAL" install -r "$APK" 2>&1 | tee "$OUT/install.txt"

EVIDENCE_ROOT="$OUT" ANDROID_SERIAL="$SERIAL" "$ROOT/scripts/footprint-cold-path-driver.sh" "$LABEL" "$RUNS"
echo "evidence: $OUT"
