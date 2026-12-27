#!/usr/bin/env bash
# The x86_64 emulator's boot, display reset, debug install and stop, shared by the footprint
# drivers that measure on `dev36`. Sourced, never run: the caller sets ROOT and keeps its own
# evidence directory and trap.
#
#   . scripts/dev36.sh
#   dev36_start "$OUT/emulator.log"
#   trap dev36_stop EXIT
#   dev36_install_debug_apk "$OUT/install.txt"
#
# `dev36_start` refuses to boot over a device already attached, because a second emulator would
# answer to a different serial while this driver measured the first.
#
# The guest has no arm64 Space, so every caller here measures the UI path only; a cell run
# remains the tablet's (ADR-0003).
set -euo pipefail

ADB="${ADB:-$(command -v adb 2>/dev/null || true)}"
[ -n "$ADB" ] || ADB="$HOME/Android/Sdk/platform-tools/adb"
EMULATOR="${EMULATOR:-$HOME/Android/Sdk/emulator/emulator}"
DEV36_SERIAL="${DEV36_SERIAL:-emulator-5554}"
AVD_NAME="${AVD_NAME:-dev36}"
APK="${APK:-$ROOT/app/build/outputs/apk/debug/app-debug.apk}"
BOOT_TIMEOUT_SECONDS="${BOOT_TIMEOUT_SECONDS:-300}"

dev36_wait_for_boot() {
  local waited=0
  "$ADB" -s "$DEV36_SERIAL" wait-for-device
  until [ "$("$ADB" -s "$DEV36_SERIAL" shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = "1" ]; do
    [ "$waited" -lt "$BOOT_TIMEOUT_SECONDS" ] || {
      echo "no boot_completed in ${BOOT_TIMEOUT_SECONDS}s" >&2
      return 1
    }
    sleep 2
    waited=$((waited + 2))
  done
}

dev36_start() { # dev36_start <emulator-log>
  [ -f "$APK" ] || {
    echo "no debug APK at $APK; build it with ./gradlew :app:assembleDebug" >&2
    return 1
  }
  if "$ADB" devices | grep -q "^${DEV36_SERIAL}[[:space:]]"; then
    echo "$DEV36_SERIAL is already up; stop it first" >&2
    return 1
  fi
  "$EMULATOR" -avd "$AVD_NAME" -no-window -no-audio -no-snapshot -gpu swiftshader_indirect \
    >"$1" 2>&1 &
  DEV36_EMULATOR_PID=$!
  dev36_wait_for_boot
}

# A `wm size` override survives the session that set it; the window the run reports has to be the
# one the emulator was left with.
dev36_prepare_display() {
  "$ADB" -s "$DEV36_SERIAL" shell wm size reset >/dev/null
  "$ADB" -s "$DEV36_SERIAL" shell wm density reset >/dev/null
  python3 "$ROOT/scripts/clear_system_anr.py" --serial "$DEV36_SERIAL" --app com.jupydroid.app \
    --adb "$ADB" || {
    echo "a system dialog holds the emulator and could not be cleared" >&2
    return 1
  }
}

dev36_install_debug_apk() { # dev36_install_debug_apk <install-log>
  "$ADB" -s "$DEV36_SERIAL" uninstall com.jupydroid.app >/dev/null 2>&1 || true
  "$ADB" -s "$DEV36_SERIAL" install --no-incremental -r "$APK" 2>&1 | tee "$1"
}

# shellcheck disable=SC2329 # called from the caller's EXIT trap
dev36_stop() {
  "$ADB" -s "$DEV36_SERIAL" emu kill >/dev/null 2>&1 || true
  [ -z "${DEV36_EMULATOR_PID:-}" ] || wait "$DEV36_EMULATOR_PID" 2>/dev/null || true
}
