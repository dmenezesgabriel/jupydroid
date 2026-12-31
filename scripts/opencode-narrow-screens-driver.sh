#!/usr/bin/env bash
# opencode 1.19.3 in a Space's terminal at the four windows a phone and the tablet give it:
# tablet portrait, tablet landscape, and a phone's portrait and landscape simulated with `wm size`
# and `wm density` on the tablet. Each mode opens a fresh terminal, records the pty's own
# `TIOCGWINSZ` answer with a calibration row of identical glyphs, runs opencode, and captures the
# frame (`docs/architecture/cross-cutting.md` §8.6 - the terminal draws to a Canvas, so the
# screenshot is the readable frame).
#
#   scripts/opencode-narrow-screens-driver.sh <action>
#
# Actions: install-apk, create, install-opencode, tablet-portrait, tablet-landscape,
# phone-portrait, phone-landscape, cleanup, all.
#
# One scratch Space (`TUI Narrow`) holds opencode's install; base's /usr/local is never touched and
# the Space is deleted by `cleanup`. Every mode installs the APK with `adb install --no-incremental
# -r` and checks that firstInstallTime did not move. Rotations, wm size and density are restored on
# EXIT, inside the same hold.
#
# TABLET ONLY (SM-X216B): only arm64 ships a rootfs (ADR-0003), and opencode's musl build is arm64.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/reporting-helpers.sh
. "$ROOT/scripts/reporting-helpers.sh"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

ACTION="${1:-all}"
EVIDENCE="${EVIDENCE_ROOT:-$ROOT/evidence/terminal-tui-narrow}"
APK="${APK:-$ROOT/app/build/outputs/apk/debug/app-debug.apk}"
FIXTURE_INSTALL="$ROOT/.maestro/fixtures/opencode-install.sh"
FLOWS="$ROOT/.maestro"
SCRATCH_NAME="TUI Narrow"
SPACE_PATH=""
SCRATCH_HOME=""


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

setting() { "${DEVICE_ADB[@]}" shell settings get system "$1" | tr -d '\r'; }
restore_setting() { # restore_setting <name> <value as read>
  case "$2" in
    null | "") return 0 ;;
  esac
  "${DEVICE_ADB[@]}" shell settings put system "$1" "$2" || true
}

SAVED_USER_ROTATION="$(setting user_rotation)"
SAVED_ACCELEROMETER_ROTATION="$(setting accelerometer_rotation)"
SAVED_WM_SIZE="$("${DEVICE_ADB[@]}" shell wm size | tr -d '\r')"
SAVED_WM_DENSITY="$("${DEVICE_ADB[@]}" shell wm density | tr -d '\r')"
THEME_STORE="files/theme-settings.json"
THEME_SAVED=""
set_dark_theme() {
  [ -z "$THEME_SAVED" ] || return 0
  THEME_SAVED="$EVIDENCE/theme-before.json"
  "${DEVICE_ADB[@]}" shell "run-as $APP cat $THEME_STORE" >"$THEME_SAVED" 2>/dev/null || true
  local payload
  payload="$(printf '{"override":"DARK"}' | base64 -w0)"
  "${DEVICE_ADB[@]}" shell "run-as $APP sh -c 'echo $payload | base64 -d > $THEME_STORE'"
}
restore_theme() {
  [ -n "$THEME_SAVED" ] || return 0
  if [ -s "$THEME_SAVED" ]; then
    local payload
    payload="$(base64 -w0 "$THEME_SAVED")"
    "${DEVICE_ADB[@]}" shell "run-as $APP sh -c 'echo $payload | base64 -d > $THEME_STORE'" || true
  else
    "${DEVICE_ADB[@]}" shell "run-as $APP rm -f $THEME_STORE" >/dev/null 2>&1 || true
  fi
}
restore_device() {
  restore_theme
  "${DEVICE_ADB[@]}" shell wm size reset >/dev/null 2>&1 || true
  "${DEVICE_ADB[@]}" shell wm density reset >/dev/null 2>&1 || true
  restore_setting user_rotation "$SAVED_USER_ROTATION"
  restore_setting accelerometer_rotation "$SAVED_ACCELEROMETER_ROTATION"
}
trap restore_device EXIT
{
  echo "user_rotation $SAVED_USER_ROTATION"
  echo "accelerometer_rotation $SAVED_ACCELEROMETER_ROTATION"
  echo "wm_size $SAVED_WM_SIZE"
  echo "wm_density $SAVED_WM_DENSITY"
} >"$EVIDENCE/device-before.txt"

first_install_time() {
  "${DEVICE_ADB[@]}" shell dumpsys package "$APP" | tr -d '\r' | sed -n 's/.*firstInstallTime=//p' | sed -n 1p
}

install_apk() {
  local before after log="$EVIDENCE/install.txt"
  before="$(first_install_time)"
  "${DEVICE_ADB[@]}" install --no-incremental -r "$APK" 2>&1 | tr -d '\r' >"$log"
  after="$(first_install_time)"
  if [ -z "$before" ] || [ "$before" != "$after" ]; then
    fail "firstInstallTime moved on install: before='$before' after='$after'; see $log"
  fi
  echo "installed $APK; firstInstallTime unchanged at $after" >>"$log"
}

find_scratch() {
  local directory config
  local directories=()
  mapfile -t directories < <("${DEVICE_ADB[@]}" shell "run-as $APP ls files/spaces" </dev/null | tr -d '\r')
  for directory in "${directories[@]}"; do
    [ -n "$directory" ] || continue
    config="$("${DEVICE_ADB[@]}" shell "run-as $APP cat files/spaces/$directory/config.json 2>/dev/null" </dev/null |
      tr -d '\r' || true)"
    case "$config" in
      *"\"name\":\"$SCRATCH_NAME\""*)
        echo "$directory"
        return 0
        ;;
    esac
  done
  return 1
}

require_scratch() {
  local id
  id="$(find_scratch)" || fail "no scratch Space named '$SCRATCH_NAME'; run $0 setup first"
  SPACE_PATH="files/spaces/$id"
  SCRATCH_HOME="$SPACE_PATH/home/jupydroid"
}

seed_scratch_file() { # seed_scratch_file <local path> <name in the scratch workspace>
  local payload
  payload="$(base64 -w0 "$1")"
  "${DEVICE_ADB[@]}" shell "run-as $APP sh -c 'echo $payload | base64 -d > \"$SCRATCH_HOME/$2\"'"
  "${DEVICE_ADB[@]}" shell "run-as $APP test -s \"$SCRATCH_HOME/$2\"" ||
    fail "seed did not land at $SCRATCH_HOME/$2"
}

wait_for_scratch_text() { # wait_for_scratch_text <name> <needle> <seconds>
  local tries=0 content
  while [ "$tries" -lt "$3" ]; do
    content="$("${DEVICE_ADB[@]}" shell "run-as $APP cat \"$SCRATCH_HOME/$1\" 2>/dev/null" | tr -d '\r' || true)"
    if printf '%s' "$content" | grep -qF "$2"; then
      printf '%s\n' "$content"
      return 0
    fi
    sleep 1
    tries=$((tries + 1))
  done
  fail "timed out waiting for $2 in $SCRATCH_HOME/$1"
}

create_scratch() {
  run_flow "$FLOWS/opencode-narrow-create.yaml" "$EVIDENCE/setup" || fail "creating the scratch Space failed"
  require_scratch
  seed_scratch_file "$FIXTURE_INSTALL" opencode-install.sh
  echo "scratch Space $SPACE_PATH is ready with opencode-install.sh seeded"
}

install_opencode() {
  require_scratch
  run_flow "$FLOWS/opencode-narrow-install.yaml" "$EVIDENCE/setup" || fail "installing opencode in $SPACE_PATH failed"
  wait_for_scratch_text install.txt "version=" 240 >"$EVIDENCE/setup/opencode-install.txt"
  echo "scratch Space $SPACE_PATH has opencode: $(tr '\n' ' ' <"$EVIDENCE/setup/opencode-install.txt")"
}

apply_display() { # apply_display <width x height or empty for physical> <density or empty> <rotation>
  "${DEVICE_ADB[@]}" shell wm size reset
  "${DEVICE_ADB[@]}" shell wm density reset
  if [ -n "$1" ]; then
    "${DEVICE_ADB[@]}" shell wm size "$1"
  fi
  if [ -n "$2" ]; then
    "${DEVICE_ADB[@]}" shell wm density "$2"
  fi
  "${DEVICE_ADB[@]}" shell settings put system accelerometer_rotation 0
  "${DEVICE_ADB[@]}" shell settings put system user_rotation "$3"
  sleep 4
}

capture_hierarchy() { # capture_hierarchy <out xml>
  "${DEVICE_ADB[@]}" shell uiautomator dump /sdcard/opencode-narrow.xml >/dev/null 2>&1 || true
  "${DEVICE_ADB[@]}" pull /sdcard/opencode-narrow.xml "$1" >/dev/null 2>&1 || true
  "${DEVICE_ADB[@]}" shell rm -f /sdcard/opencode-narrow.xml || true
}

run_mode() { # run_mode <name> <width x height> <density> <rotation>
  local name="$1" size="$2" density="$3" rotation="$4" out="$EVIDENCE/$1"
  require_scratch
  "${DEVICE_ADB[@]}" shell "run-as $APP rm -f \"$SCRATCH_HOME/narrow-grid.txt\"" || true
  mkdir -p "$out"
  set_dark_theme
  apply_display "$size" "$density" "$rotation"
  {
    echo "mode $name"
    echo "wm_size $("${DEVICE_ADB[@]}" shell wm size | tr -d '\r')"
    echo "wm_density $("${DEVICE_ADB[@]}" shell wm density | tr -d '\r')"
    echo "am_get_config $("${DEVICE_ADB[@]}" shell am get-config | tr -d '\r')"
  } >"$out/device.txt"
  run_flow "$FLOWS/opencode-narrow-mode.yaml" "$out" || fail "mode $name's flow failed; see $out/maestro.log"
  "${DEVICE_ADB[@]}" shell "run-as $APP cat \"$SCRATCH_HOME/narrow-grid.txt\"" | tr -d '\r' >"$out/pane-size.txt"
  [ -s "$out/pane-size.txt" ] || fail "mode $name wrote no pty size"
  capture_hierarchy "$out/splash.xml"
  python3 "$ROOT/scripts/read_terminal_block_seams.py" \
    --frame "$out/02-splash.png" --dump "$out/splash.xml" \
    --calibration "$out/00-pitch.png" | tee "$out/measure.txt"
  echo "mode $name done: pty size $(cat "$out/pane-size.txt")"
}

cleanup() {
  if find_scratch >/dev/null; then
    run_flow "$FLOWS/opencode-narrow-delete.yaml" "$EVIDENCE/cleanup" || fail "deleting the scratch Space failed"
  fi
  if find_scratch >/dev/null; then
    fail "scratch Space $SCRATCH_NAME still exists after cleanup"
  fi
  echo "scratch Space $SCRATCH_NAME removed"
}

case "$ACTION" in
  install-apk) install_apk ;;
  create) create_scratch ;;
  install-opencode) install_opencode ;;
  tablet-portrait) run_mode tablet-portrait "" "" 0 ;;
  tablet-landscape) run_mode tablet-landscape "" "" 1 ;;
  phone-portrait) run_mode phone-portrait 1080x2340 420 0 ;;
  phone-landscape) run_mode phone-landscape 1080x2340 420 1 ;;
  cleanup) cleanup ;;
  all)
    install_apk
    create_scratch
    install_opencode
    run_mode tablet-portrait "" "" 0
    run_mode tablet-landscape "" "" 1
    run_mode phone-portrait 1080x2340 420 0
    run_mode phone-landscape 1080x2340 420 1
    cleanup
    ;;
  *)
    fail "unknown action '$ACTION'; expected install-apk, create, install-opencode, tablet-portrait, tablet-landscape, phone-portrait, phone-landscape, cleanup or all"
    ;;
esac
