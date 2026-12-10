#!/usr/bin/env bash
# An environment made before the activation rewrite repairs itself the first time it is entered
# after the update - the demo and the measurement behind it (ADR-0218).
#
# Three builds, because the state is an *update*: `OLD_APK` (built from 0caede4dd, before
# ADR-0215) makes `~/test-123` the old way and leaves its mirror newer than its `bin` with
# `activate` untouched; `HEAD_APK` (this tree before the fix) enters it and must fail; the build in
# `app/build/outputs/apk/debug/` (this tree with the fix) enters it, with no explicit sync, and
# must answer `42` and one prompt name. The driver installs each in place (`adb install -r`), so
# the environment survives every update - which is the point.
#
# Make the two extra builds beside the tree, then run it:
#
#   git worktree add ../jupydroid-jd159-prefix 0caede4dd
#   (cd ../jupydroid-jd159-prefix && ./gradlew :app:assembleDebug)
#   git worktree add ../jupydroid-jd159-head <the fix's parent>
#   (cd ../jupydroid-jd159-head && ./gradlew :app:assembleDebug)
#   OLD_APK=../jupydroid-jd159-prefix/app/build/outputs/apk/debug/app-debug.apk \
#   HEAD_APK=../jupydroid-jd159-head/app/build/outputs/apk/debug/app-debug.apk \
#     nice -n 10 timeout 3000 scripts/environment-repairs-after-update-driver.sh
#
# Readings, each off a capture and a dump of the same moment (`capture_hierarchy` runs right after
# the flow that left the screen, because a dump can only be taken of the screen in front of it):
#   - the old state: `activate` carries no rewrite, the mirror is newer than `bin`;
#   - the red: after the `cd`, `activate` still carries none, `ipython` resolves to the raw
#     console script, the prompt is doubled and `ipython -c 'print(6*7)'` dies of the trap;
#   - the green: after the `cd` alone, `activate` carries the rewrite, `ipython` resolves through
#     the mirror, the prompt names the environment once and the expression prints `42`;
#   - after a kill and relaunch: the same, from disk, with no sync and no install.
#
# TABLET ONLY (SM-X216B): the environment's interpreter is the gnu payload, which only arm64 ships
# a rootfs for (ADR-0003). Builds nothing itself; run it with devjob or under nice, as above.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"   # maestro is a JVM tool and needs JAVA_HOME too
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

EVIDENCE="${EVIDENCE_ROOT:-$ROOT/evidence/jd-159}"
FLOWS="$ROOT/.maestro"
OLD_APK="${OLD_APK:-$EVIDENCE/old.apk}"
HEAD_APK="${HEAD_APK:-$EVIDENCE/head.apk}"
APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
ANSWERS="$EVIDENCE/answers"
ASSERTIONS="$EVIDENCE/assertions.txt"

fail() { echo "$1" >&2; exit 1; }

in_app() { "${DEVICE_ADB[@]}" shell "run-as $APP sh -c '$1'" | tr -d '\r'; }

capture() { # capture <label> <command...>
  local label="$1"
  shift
  { echo "# $label"; "$@" || echo "(exit $?)"; echo; } >>"$EVIDENCE/captures.txt"
}

capture_hierarchy() { # capture_hierarchy <label>
  local label="$1"
  "${DEVICE_ADB[@]}" shell uiautomator dump /sdcard/jd-159.xml >/dev/null 2>&1 || true
  "${DEVICE_ADB[@]}" pull /sdcard/jd-159.xml "$EVIDENCE/hierarchy-$label.xml" >/dev/null 2>&1 || true
  "${DEVICE_ADB[@]}" shell rm -f /sdcard/jd-159.xml >/dev/null 2>&1 || true
}

pull_answers() {
  mkdir -p "$ANSWERS"
  local name
  for name in "$@"; do
    in_app "cat \"$NOTEBOOK_DIR/$name\" 2>/dev/null" >"$ANSWERS/$name" || true
  done
}

install_build() { # install_build <apk> <label>
  [ -f "$1" ] || fail "no APK at $1: $2"
  "${DEVICE_ADB[@]}" install -r "$1" 2>&1 | tr -d '\r' >>"$EVIDENCE/install.txt"
}

expect() { # expect <file> <description> <grep -E pattern>
  local file="$1" description="$2" pattern="$3"
  if grep -Eq "$pattern" "$ANSWERS/$file"; then
    echo "PASS $file: $description" >>"$ASSERTIONS"
  else
    echo "FAIL $file: $description (no line matches /$pattern/)" >>"$ASSERTIONS"
    FAILURES=$((FAILURES + 1))
  fi
}

refuse() { # refuse <file> <description> <grep -E pattern>
  local file="$1" description="$2" pattern="$3"
  if grep -Eq "$pattern" "$ANSWERS/$file"; then
    echo "FAIL $file: $description (matched /$pattern/)" >>"$ASSERTIONS"
    FAILURES=$((FAILURES + 1))
  else
    echo "PASS $file: $description" >>"$ASSERTIONS"
  fi
}

FAILURES=0

MODEL="$("$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B|SM-X216B) ;;
  *) fail "refused: this driver must run on the tablet (SM-X216B); this is '$MODEL'" ;;
esac
[ -f "$APK" ] || fail "no APK at $APK: build the fix with ./gradlew :app:assembleDebug"

mapfile -t DEVICE_ADB < <(device_adb)
require_installed_app
require_unlocked_device
mkdir -p "$EVIDENCE"
: >"$EVIDENCE/captures.txt"
: >"$EVIDENCE/assertions.txt"
: >"$EVIDENCE/install.txt"

# Every device setting this driver could be tempted to change, read first and put back on the way
# out from what was read - never a remembered default.
setting() { "${DEVICE_ADB[@]}" shell settings get system "$1" | tr -d '\r'; }
SAVED_USER_ROTATION="$(setting user_rotation)"
SAVED_ACCELEROMETER_ROTATION="$(setting accelerometer_rotation)"
SAVED_FONT_SCALE="$(setting font_scale)"
restore_setting() { # restore_setting <name> <value as read>
  case "$2" in
    null | "") return 0 ;;
  esac
  "${DEVICE_ADB[@]}" shell settings put system "$1" "$2"
}
restore_device() {
  restore_setting user_rotation "$SAVED_USER_ROTATION"
  restore_setting accelerometer_rotation "$SAVED_ACCELEROMETER_ROTATION"
  restore_setting font_scale "$SAVED_FONT_SCALE"
}
trap restore_device EXIT
{
  echo "user_rotation=$SAVED_USER_ROTATION"
  echo "accelerometer_rotation=$SAVED_ACCELEROMETER_ROTATION"
  echo "font_scale=$SAVED_FONT_SCALE"
} >"$EVIDENCE/device-state.txt"

# 1. The environment, made the old way.
echo "=== 1. ~/test-123 made by the build before the rewrite ==="
install_build "$OLD_APK" "the environment's old build"
reset_notebooks
run_flow "$FLOWS/environment-repairs-after-update-part1-old.yaml" "$EVIDENCE"
capture_hierarchy 01-old-environment
wait_for_workspace_text "00-old-done.txt" "done" 900 || fail "the old environment was never made"
pull_answers 10-create.txt 11-pip.txt 11b-which-pip.txt 12-rewritten.txt 13-times.txt
capture "create" cat "$ANSWERS/10-create.txt"
capture "pip install ipython" cat "$ANSWERS/11-pip.txt"
capture "which pip" cat "$ANSWERS/11b-which-pip.txt"
expect 10-create.txt "the environment was created" '^create-rc=0$'
expect 11-pip.txt "ipython installed into the environment" '^pip-rc=0$'
expect 11-pip.txt "the install resolved the environment's own ipython" 'ipython'
# `command -v pip` answers "pip": the bare-pip hint the terminal ships is a shell function, so the name
# is not a path here. What proves the install ran the environment's pip is where it wrote -
# `.venv/lib/python3.12/site-packages` in 11-pip.txt - and that the environment owns an `ipython`
# console script at all (22-which.txt on the red build). 
expect 12-rewritten.txt "the old build never rewrote its activation" '^0$'
expect 13-times.txt "the old environment's mirror is the newest thing in it" '^mirror-newer$'

# 2. This tree before the fix: the update must not leave it broken, and does.
echo "=== 2. the same environment entered by this tree before the fix (red) ==="
install_build "$HEAD_APK" "this tree before the fix"
run_flow "$FLOWS/environment-repairs-after-update-part2-red.yaml" "$EVIDENCE"
capture_hierarchy 02-red
wait_for_workspace_text "00-red-done.txt" "done" 300 || fail "the red run never finished"
pull_answers 20-rewritten-after-cd.txt 21-prompt.txt 22-which.txt 23-ipython.txt
capture "red: activation" cat "$ANSWERS/20-rewritten-after-cd.txt"
capture "red: prompt" cat "$ANSWERS/21-prompt.txt"
capture "red: which ipython" cat "$ANSWERS/22-which.txt"
capture "red: ipython" cat "$ANSWERS/23-ipython.txt"
expect 20-rewritten-after-cd.txt "the cd repaired nothing before the fix" '^0$'
expect 21-prompt.txt "the prompt names the environment twice before the fix" '^\(\(\.venv\) \)'
expect 22-which.txt "ipython is the raw console script before the fix" '^/home/jupydroid/test-123/\.venv/bin/ipython$'
expect 23-ipython.txt "the raw interpreter dies of the refused system call" 'invalid system call|Bad system call'
refuse 23-ipython.txt "the raw interpreter never evaluates the expression" '^42$'

# 3. This tree with the fix: the first `cd` repairs it, with no explicit sync.
echo "=== 3. the same environment entered by this tree with the fix (green, no sync) ==="
install_build "$APK" "this tree with the fix"
run_flow "$FLOWS/environment-repairs-after-update-part3-green.yaml" "$EVIDENCE"
capture_hierarchy 03-green
wait_for_workspace_text "00-green-done.txt" "done" 300 || fail "the green run never finished"
pull_answers 30-rewritten-after-cd.txt 31-prompt.txt 32-which.txt 33-ipython.txt
capture "green: activation" cat "$ANSWERS/30-rewritten-after-cd.txt"
capture "green: prompt" cat "$ANSWERS/31-prompt.txt"
capture "green: which ipython" cat "$ANSWERS/32-which.txt"
capture "green: ipython" cat "$ANSWERS/33-ipython.txt"
expect 30-rewritten-after-cd.txt "the first cd rewrote the activation, with no sync typed" '^1$'
expect 31-prompt.txt "the prompt names the environment once, and the project once" '^\(\.venv\) \(test-123\) '
refuse 31-prompt.txt "the prompt wraps no name twice" '\(\(\.venv\)\)'
expect 32-which.txt "ipython resolves through the wrapper mirror" '^/home/jupydroid/test-123/\.venv/\.jupydroid/bin/ipython$'
expect 33-ipython.txt "the expression evaluates" '^42$'
expect 33-ipython.txt "the interpreter exits cleanly" '^rc=0$'
refuse 33-ipython.txt "no refused system call" 'invalid system call|Bad system call'

# 4. Kill and relaunch: the repair is in the file, not in memory.
echo "=== 4. killed and relaunched, entered again ==="
"${DEVICE_ADB[@]}" shell am force-stop "$APP"
run_flow "$FLOWS/environment-repairs-after-update-part4-relaunch.yaml" "$EVIDENCE"
capture_hierarchy 04-relaunch
wait_for_workspace_text "00-relaunch-done.txt" "done" 300 || fail "the relaunch run never finished"
pull_answers 41-prompt.txt 42-which.txt 43-ipython.txt
capture "relaunch: prompt" cat "$ANSWERS/41-prompt.txt"
capture "relaunch: which ipython" cat "$ANSWERS/42-which.txt"
capture "relaunch: ipython" cat "$ANSWERS/43-ipython.txt"
expect 43-ipython.txt "the expression still evaluates after a relaunch" '^42$'
expect 43-ipython.txt "the interpreter still exits cleanly" '^rc=0$'
expect 41-prompt.txt "the prompt still names both once" '^\(\.venv\) \(test-123\) '
expect 42-which.txt "ipython still resolves through the mirror" '^/home/jupydroid/test-123/\.venv/\.jupydroid/bin/ipython$'

{
  echo "== assertions =="
  cat "$ASSERTIONS"
  echo "== exit: $FAILURES failing =="
} | tee "$EVIDENCE/summary.txt"

[ "$FAILURES" -eq 0 ] || fail "$FAILURES assertion(s) failed; see $EVIDENCE/summary.txt"
echo "all assertions passed"
