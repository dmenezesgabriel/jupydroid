#!/usr/bin/env bash
# The official Colab CLI in a Space: created as a scratch Space of its own, installed from the
# Tools section in Settings, its keyring token persisted across an app kill/relaunch and an APK
# upgrade, and the copy-paste OAuth URL from `colab new` opened in Chrome as a pop-up up to
# Google's consent screen. The driver never types Google credentials or an authorization code.
#
#   STEP=create scripts/colab-cli-driver.sh   # evidence lands in the gitignored local directory
#   STEP=$VL   # create | install | terminal | upgrade | relaunch | signin | uninstall | cleanup | all
#
# TABLET ONLY (SM-X216B): the install, probe, keyring socket, `colab` commands and Android
# Keystore live in the real Space runtime; the emulator falls back to the fake kernel and has no
# Space rootfs. One STEP per `timeout 290 devjob --device R9XX6051KZZ ...` hold keeps holds short.
#
# The scratch Space is named `jd165`; no user Space is read or written except base, read-only, in
# the never-installed check. Cleanup deletes the scratch Space and its keyring files.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

MODEL="$("$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B|SM-X216B) ;;
  *) echo "refused: this driver must run on the tablet (SM-X216B); this is '$MODEL'"; exit 1 ;;
esac

EVIDENCE="${EVIDENCE_DIR:-$ROOT/evidence/jd-165}"
STEP="${STEP:-all}"
FLOWS="$ROOT/.maestro/colab-cli"
FIXTURES="$ROOT/.maestro/fixtures/colab-cli"
APK="${APK:-$ROOT/app/build/outputs/apk/debug/app-debug.apk}"
SCRATCH_NAME="jd165"
SCRATCH_ID=""
SCRATCH_WORKSPACE=""
mapfile -t DEVICE_ADB < <(device_adb)

mkdir -p "$EVIDENCE"

fail() { echo "$1" >&2; exit 1; }

space_ids() {
  "${DEVICE_ADB[@]}" shell "run-as $APP ls files/spaces 2>/dev/null" | tr -d '\r' | grep -v '^\.' || true
}

space_has_scratch_name() { # space_has_scratch_name <space id>
  local config
  config="$("${DEVICE_ADB[@]}" shell "run-as $APP cat 'files/spaces/$1/config.json' 2>/dev/null" | tr -d '\r')"
  [ -n "$config" ] || return 1
  python3 -c 'import json,sys; raise SystemExit(0 if json.loads(sys.stdin.read()).get("name") == sys.argv[1] else 1)' "$SCRATCH_NAME" <<<"$config"
}

scratch_id() {
  local id
  while read -r id; do
    [ -n "$id" ] || continue
    if space_has_scratch_name "$id"; then
      printf '%s\n' "$id"
      return 0
    fi
  done < <(space_ids)
  return 1
}

require_scratch() {
  SCRATCH_ID="$(scratch_id || true)"
  if [ -z "$SCRATCH_ID" ] && [ -f "$EVIDENCE/scratch-id.txt" ]; then
    local saved
    saved="$(tr -d '\r\n' <"$EVIDENCE/scratch-id.txt")"
    if space_has_scratch_name "$saved"; then SCRATCH_ID="$saved"; fi
  fi
  [ -n "$SCRATCH_ID" ] || fail "scratch Space '$SCRATCH_NAME' not found; run STEP=create first"
  SCRATCH_WORKSPACE="files/spaces/$SCRATCH_ID/home/jupydroid"
  printf '%s' "$SCRATCH_ID" >"$EVIDENCE/scratch-id.txt"
}

seed_scratch_fixture() { # seed_scratch_fixture <fixture name> [remote relative path]
  local fixture="$1" relative="${2:-$1}" remote payload
  remote="$SCRATCH_WORKSPACE/$relative"
  payload="$(base64 -w0 "$FIXTURES/$fixture")"
  "${DEVICE_ADB[@]}" shell run-as "$APP" mkdir -p "$(dirname "$remote")"
  "${DEVICE_ADB[@]}" shell "run-as $APP sh -c 'echo $payload | base64 -d > \"$remote\"'"
  "${DEVICE_ADB[@]}" shell "run-as $APP test -s '$remote'" || fail "fixture '$fixture' did not land at '$remote'"
}

read_scratch_file() { # read_scratch_file <relative path>
  "${DEVICE_ADB[@]}" shell "run-as $APP cat '$SCRATCH_WORKSPACE/$1'"
}

wait_scratch_text() { # wait_scratch_text <relative path> <needle> <timeout seconds>
  local relative="$1" needle="$2" timeout="$3" deadline=$((SECONDS + $3))
  while [ "$SECONDS" -lt "$deadline" ]; do
    if "${DEVICE_ADB[@]}" shell "run-as $APP grep -qF '$needle' '$SCRATCH_WORKSPACE/$relative' 2>/dev/null"; then
      echo "$relative contains '$needle'"
      return 0
    fi
    sleep 2
  done
  echo "timed out waiting for '$needle' in $relative" >&2
  "${DEVICE_ADB[@]}" shell "run-as $APP cat '$SCRATCH_WORKSPACE/$relative' 2>&1" >&2 || true
  return 1
}

space_kib() {
  "${DEVICE_ADB[@]}" shell "run-as $APP du -sk 'files/spaces/$SCRATCH_ID'" | tr -d '\r' | awk '{print $1}'
}

first_install_time() {
  "${DEVICE_ADB[@]}" shell dumpsys package "$APP" | tr -d '\r' | sed -n 's/.*firstInstallTime=//p' | sed -n '1p'
}

step_create() {
  local existing before_ids created
  existing="$(scratch_id || true)"
  before_ids="$(space_ids)"
  run_flow "$FLOWS-part1-create.yaml" "$EVIDENCE/01-create" || fail "create flow failed"
  created="$(scratch_id || true)"
  if [ -z "$created" ] && [ -n "$existing" ]; then created="$existing"; fi
  if [ -z "$created" ] && [ -f "$EVIDENCE/scratch-id.txt" ]; then
    created="$(tr -d '\r\n' <"$EVIDENCE/scratch-id.txt")"
  fi
  if [ -z "$created" ]; then
    created="$(comm -13 <(printf '%s\n' "$before_ids" | sort) <(space_ids | sort) | sed -n '1p')"
  fi
  [ -n "$created" ] || fail "no new Space directory appeared after the create flow"
  printf '%s' "$created" >"$EVIDENCE/scratch-id.txt"
  require_scratch
  space_kib >"$EVIDENCE/01-create/kib-before.txt"
  record_device "$EVIDENCE/01-create"
}

step_install() {
  require_scratch
  local before after
  before="$(space_kib)"
  run_flow "$FLOWS-part2a-install-start.yaml" "$EVIDENCE/02a-install-start" || fail "install start flow failed"
  sleep 2
  "${DEVICE_ADB[@]}" shell am force-stop "$APP"
  "${DEVICE_ADB[@]}" shell "run-as $APP ls -l 'files/spaces/$SCRATCH_ID/pkgs' 2>/dev/null | head -5" \
    >"$EVIDENCE/02a-install-start/pkgs-after-kill.txt" || true
  "${DEVICE_ADB[@]}" shell logcat -d -s JupydroidSpace >"$EVIDENCE/02a-install-start/logcat-kill.txt" 2>&1 || true
  run_flow "$FLOWS-part2b-install-resume.yaml" "$EVIDENCE/02b-install-resume" || fail "install resume flow failed"
  after="$(space_kib)"
  {
    echo "scratch=$SCRATCH_ID"
    echo "kib-before=$before"
    echo "kib-after=$after"
    echo "kib-added=$((after - before))"
  } | tee "$EVIDENCE/install-size.txt"
}

step_terminal() {
  require_scratch
  seed_scratch_fixture terminal.sh jd165-terminal.sh
  seed_scratch_fixture sessions.json .config/colab-cli/sessions.json
  run_flow "$FLOWS-part3-terminal.yaml" "$EVIDENCE/03-terminal" || fail "terminal flow failed"
  wait_scratch_text jd165-terminal.out jd165-terminal-done 120 || fail "terminal diagnostics did not finish"
  read_scratch_file jd165-terminal.out >"$EVIDENCE/terminal-output.txt"
  cat "$EVIDENCE/terminal-output.txt"
  for needle in "colab-version-rc=0" "read=secret-123" \
    "jupydroid: open this URL in the device browser: https://colab.research.google.com" \
    "no SSH public key found in ~/.ssh/"; do
    grep -qF "$needle" "$EVIDENCE/terminal-output.txt" ||
      fail "terminal output is missing '$needle'"
  done
  "${DEVICE_ADB[@]}" shell "run-as $APP ls -l 'files/space-keyrings/$SCRATCH_ID' 2>/dev/null" \
    >"$EVIDENCE/keyring-files.txt" || true
  cat "$EVIDENCE/keyring-files.txt"
  if "${DEVICE_ADB[@]}" shell "run-as $APP grep -R -q 'secret-123' 'files/space-keyrings/$SCRATCH_ID' 2>/dev/null"; then
    fail "plaintext token found in the Space keyring files"
  else
    echo "keyring files carry no plaintext 'secret-123'" | tee -a "$EVIDENCE/keyring-files.txt"
  fi
}

step_upgrade() {
  [ -f "$APK" ] || fail "no APK at $APK"
  local before after
  before="$(first_install_time)"
  "${DEVICE_ADB[@]}" install --no-incremental -r "$APK" 2>&1 | tee "$EVIDENCE/upgrade-install.txt"
  after="$(first_install_time)"
  {
    echo "firstInstallTime-before=$before"
    echo "firstInstallTime-after=$after"
  } | tee -a "$EVIDENCE/upgrade-install.txt"
  [ "$before" = "$after" ] || fail "firstInstallTime changed across install --no-incremental -r"
}

step_relaunch() {
  require_scratch
  seed_scratch_fixture second.sh jd165-second.sh
  run_flow "$FLOWS-part5-relaunch.yaml" "$EVIDENCE/05-relaunch" || fail "relaunch flow failed"
  wait_scratch_text jd165-second.out jd165-second-done 120 || fail "second keyring command did not finish"
  read_scratch_file jd165-second.out >"$EVIDENCE/second-output.txt"
  cat "$EVIDENCE/second-output.txt"
  grep -qF "read=secret-123" "$EVIDENCE/second-output.txt" ||
    fail "second process did not read the stored keyring token"
  grep -qF "missing=None" "$EVIDENCE/second-output.txt" ||
    fail "absent keyring entry did not read None"
  run_flow "$FLOWS-part6-base-no-trace.yaml" "$EVIDENCE/06-base-no-trace" || fail "base no-trace flow failed"
  {
    echo "# base has no trace of the Colab CLI install"
    for path in \
      "files/spaces/base/usr/local/bin/colab" \
      "files/spaces/base/pkgs/bin/colab" \
      "files/spaces/base/usr/local/bin/jupydroid-open-url" \
      "files/spaces/base/pkgs/lib/python3.12/site-packages/jupydroid_keyring.py" \
      "files/space-keyrings/base"; do
      if "${DEVICE_ADB[@]}" shell "run-as $APP test -e '$path'"; then
        echo "UNEXPECTED: $path exists"
      else
        echo "absent: $path"
      fi
    done
  } | tee "$EVIDENCE/base-no-trace.txt"
  ! grep -q "^UNEXPECTED:" "$EVIDENCE/base-no-trace.txt" || fail "base carries a trace of Colab"
}

step_signin() {
  require_scratch
  "${DEVICE_ADB[@]}" shell "run-as $APP rm -f '$SCRATCH_WORKSPACE/.config/colab-cli/sessions.json'"
  seed_scratch_fixture signin.sh jd165-signin.sh
  run_flow "$FLOWS-part4-signin.yaml" "$EVIDENCE/04-signin" || fail "sign-in start flow failed"
  wait_scratch_text colab-signin.log "https://accounts.google.com" 60 || fail "colab new printed no OAuth URL"
  read_scratch_file colab-signin.log >"$EVIDENCE/colab-signin-log.txt"
  local url
  url="$(grep -oE 'https://accounts\.google\.com[^[:space:]]+' "$EVIDENCE/colab-signin-log.txt" | sed -n '1p')"
  [ -n "$url" ] || fail "no accounts.google.com URL in colab-signin.log"
  echo "opening OAuth URL in Chrome pop-up (no credentials typed): $url" | tee "$EVIDENCE/consent-open.txt"
  "${DEVICE_ADB[@]}" shell "am start --windowingMode 5 -a android.intent.action.VIEW -d '$url'"
  sleep 15
  "${DEVICE_ADB[@]}" exec-out screencap -p >"$EVIDENCE/09-consent-screen.png"
  "${DEVICE_ADB[@]}" shell "dumpsys activity activities | grep -m1 ResumedActivity" \
    >"$EVIDENCE/consent-resumed.txt" 2>&1 || true
  # Stop at the consent screen: leave the pop-up the way the memory records, restoring Chrome out
  # of freeform without force-stopping another app.
  "${DEVICE_ADB[@]}" shell "am start --windowingMode 1 -n com.android.chrome/com.google.android.apps.chrome.Main" \
    >/dev/null 2>&1 || true
  "${DEVICE_ADB[@]}" shell input keyevent KEYCODE_HOME >/dev/null 2>&1 || true
}

step_base() {
  run_flow "$FLOWS-part6-base-no-trace.yaml" "$EVIDENCE/06-base-no-trace" || fail "base no-trace flow failed"
  {
    echo "# base has no trace of the Colab CLI install"
    for path in \
      "files/spaces/base/usr/local/bin/colab" \
      "files/spaces/base/pkgs/bin/colab" \
      "files/spaces/base/usr/local/bin/jupydroid-open-url" \
      "files/spaces/base/pkgs/lib/python3.12/site-packages/jupydroid_keyring.py" \
      "files/space-keyrings/base"; do
      if "${DEVICE_ADB[@]}" shell "run-as $APP test -e '$path'"; then
        echo "UNEXPECTED: $path exists"
      else
        echo "absent: $path"
      fi
    done
  } | tee "$EVIDENCE/base-no-trace.txt"
  ! grep -q "^UNEXPECTED:" "$EVIDENCE/base-no-trace.txt" || fail "base carries a trace of Colab"
}

step_uninstall() {
  require_scratch
  seed_scratch_fixture uninstall.sh jd165-uninstall.sh
  run_flow "$FLOWS-part7a-uninstall.yaml" "$EVIDENCE/07a-uninstall" || fail "uninstall terminal flow failed"
  wait_scratch_text jd165-uninstall.out jd165-uninstall-done 120 || fail "pip uninstall did not finish"
  read_scratch_file jd165-uninstall.out >"$EVIDENCE/uninstall-output.txt"
  cat "$EVIDENCE/uninstall-output.txt"
  grep -qF "colab=missing" "$EVIDENCE/uninstall-output.txt" || fail "colab still on PATH after uninstall"
  run_flow "$FLOWS-part7b-reoffer.yaml" "$EVIDENCE/07b-reoffer" || fail "Settings did not re-offer and reinstall"
  {
    echo "pkgs-bin-colab:"
    "${DEVICE_ADB[@]}" shell "run-as $APP ls -l 'files/spaces/$SCRATCH_ID/pkgs/bin/colab' 2>&1"
    if "${DEVICE_ADB[@]}" shell "run-as $APP test -e 'files/spaces/$SCRATCH_ID/usr/bin/colab'"; then
      echo "UNEXPECTED: system /usr/bin/colab exists"
    else
      echo "absent: files/spaces/$SCRATCH_ID/usr/bin/colab"
    fi
  } | tee "$EVIDENCE/install-location.txt"
  grep -qF "pkgs/bin/colab" "$EVIDENCE/install-location.txt" ||
    fail "reinstalled colab did not land in the Space user base pkgs/bin"
  ! grep -q "^UNEXPECTED:" "$EVIDENCE/install-location.txt" ||
    fail "colab installed into the image's /usr/bin instead of pkgs"
}

step_cleanup() {
  local id
  id="$(scratch_id || true)"
  [ -n "$id" ] || id="$(tr -d '\r\n' <"$EVIDENCE/scratch-id.txt" 2>/dev/null || true)"
  if [ -n "$id" ] && "${DEVICE_ADB[@]}" shell "run-as $APP test -d 'files/spaces/$id'"; then
    run_flow "$FLOWS-part8-delete.yaml" "$EVIDENCE/08-delete" || fail "scratch delete flow failed"
  fi
  if [ -n "$id" ]; then
    "${DEVICE_ADB[@]}" shell "run-as $APP rm -rf 'files/space-keyrings/$id'" || true
    if "${DEVICE_ADB[@]}" shell "run-as $APP test -d 'files/spaces/$id'"; then
      fail "scratch Space directory files/spaces/$id still exists after cleanup"
    fi
    echo "removed scratch Space $id and its keyring files" | tee "$EVIDENCE/cleanup.txt"
  fi
}

run_step() {
  case "$1" in
    create) step_create ;;
    install) step_install ;;
    terminal) step_terminal ;;
    upgrade) step_upgrade ;;
    relaunch) step_relaunch ;;
    signin) step_signin ;;
    base) step_base ;;
    uninstall) step_uninstall ;;
    cleanup) step_cleanup ;;
    *) fail "unknown STEP '$1'; expected create, install, terminal, upgrade, relaunch, signin, base, uninstall, cleanup or all" ;;
  esac
}

if [ "$STEP" = "all" ]; then
  for part in create install terminal upgrade relaunch signin uninstall cleanup; do
    run_step "$part"
  done
else
  run_step "$STEP"
fi
