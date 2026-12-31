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
#   cp -r app/src/main/jniLibs ../jupydroid-jd159-prefix/app/src/main/jniLibs   # gitignored
#   (cd ../jupydroid-jd159-prefix && ./gradlew :app:assembleDebug)
#   git worktree add ../jupydroid-jd159-head <the fix's parent>
#   cp -r app/src/main/jniLibs ../jupydroid-jd159-head/app/src/main/jniLibs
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
#   - the green at the `cd`: the `cd` alone left the rewrite in `activate` - its own screenshot and
#     dump, taken before `activate` is sourced;
#   - the green at the `42`: the prompt names both once, `ipython` resolves through the mirror and
#     the expression prints `42` - its own screenshot and dump;
#   - after a kill and relaunch: the same, from disk, with no install - and the `cd` asks the
#     helper whether anything is stale and runs no sync, which the call log below records.
#
# "No sync" is read from the helper's own calls, because nothing else can see it. A sync of an
# environment that is already current rewrites nothing - `sync_environment` returns before its
# `touch` when the mirror is not stale - so every timestamp it could be asked about is unchanged,
# and a driver comparing them stays green against a hook that syncs on every `cd`. The shell
# history cannot see it either: history holds typed commands, and the sync a `cd` pays for is run
# by the hook. `install_helper_probe` puts a `jupydroid-env` in `/pkgs/bin` - the first entry of
# the terminal's PATH (SpaceRuntime.spacePath), so the same rule that lets a pip console script
# shadow the image's - that appends its arguments to `$HOME/.jupydroid-env-calls` and execs the
# real helper. Part 3 reads the two calls a stale environment costs; part 4 resets the log and
# must read the question with no `sync` after it.
#
# TABLET ONLY (SM-X216B): the environment's interpreter is the gnu payload, which only arm64 ships
# a rootfs for (ADR-0003). Builds nothing itself; run it with devjob or under nice, as above.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/reporting-helpers.sh
. "$ROOT/scripts/reporting-helpers.sh"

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


in_app() { "${DEVICE_ADB[@]}" shell "run-as $APP sh -c '$1'" | tr -d '\r'; }


capture_hierarchy() { # capture_hierarchy <label>
  local label="$1"
  "${DEVICE_ADB[@]}" shell uiautomator dump /sdcard/jd-159.xml >/dev/null 2>&1 || true
  "${DEVICE_ADB[@]}" pull /sdcard/jd-159.xml "$EVIDENCE/hierarchy-$label.xml" >/dev/null 2>&1 || true
  "${DEVICE_ADB[@]}" shell rm -f /sdcard/jd-159.xml >/dev/null 2>&1 || true
}

pull_answer() { # pull_answer <workspace file> <answer file>
  mkdir -p "$ANSWERS"
  in_app "cat \"$NOTEBOOK_DIR/$1\" 2>/dev/null" >"$ANSWERS/$2" || true
}

pull_answers() {
  local name
  for name in "$@"; do
    pull_answer "$name" "$name"
  done
}

install_build() { # install_build <apk> <label>
  [ -f "$1" ] || fail "no APK at $1: $2"
  "${DEVICE_ADB[@]}" install --no-incremental -r "$1" 2>&1 | tr -d '\r' >>"$EVIDENCE/install.txt"
}

SPACE="files/spaces/base"

# The instrument that makes "no sync" observable: a `jupydroid-env` on the terminal's PATH that
# records each call and forwards it. `/pkgs/bin` is the first entry of the PATH a Space's shell is
# given (SpaceRuntime.spacePath) and the image's helper is `/usr/local/bin/jupydroid-env`, so while
# this is installed the name a `cd` hook runs is this one. It is what neither a timestamp nor the
# shell history can be: the log of whether a `cd` paid for a sync.
install_helper_probe() {
  local payload
  payload="$(base64 -w0 <<'SH'
#!/bin/sh
# Installed by scripts/environment-repairs-after-update-driver.sh: one line per jupydroid-env call
# a shell makes, which is where a sync the `cd` hook runs can be seen at all.
printf "%s\n" "$*" >> "$HOME/.jupydroid-env-calls"
exec /usr/local/bin/jupydroid-env "$@"
SH
)"
  "${DEVICE_ADB[@]}" shell "run-as $APP sh -c 'mkdir -p $SPACE/pkgs/bin && echo $payload | base64 -d > $SPACE/pkgs/bin/jupydroid-env && chmod 0755 $SPACE/pkgs/bin/jupydroid-env'"
  in_app "test -x $SPACE/pkgs/bin/jupydroid-env" >/dev/null ||
    fail "$SPACE/pkgs/bin/jupydroid-env did not land executable; an empty call log would read as a hook that asked nothing"
}

remove_helper_probe() {
  in_app "rm -f $SPACE/pkgs/bin/jupydroid-env \"$NOTEBOOK_DIR/.jupydroid-env-calls\"" >/dev/null || true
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
# The probe is this run's instrument and not part of the Space: it goes with the settings, so a
# Space left on the tablet is the one the person had, not one with a logger on its PATH.
on_exit() {
  remove_helper_probe
  restore_device
}
trap on_exit EXIT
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
capture "$EVIDENCE/captures.txt" "create" cat "$ANSWERS/10-create.txt"
capture "$EVIDENCE/captures.txt" "pip install ipython" cat "$ANSWERS/11-pip.txt"
capture "$EVIDENCE/captures.txt" "which pip" cat "$ANSWERS/11b-which-pip.txt"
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
capture "$EVIDENCE/captures.txt" "red: activation" cat "$ANSWERS/20-rewritten-after-cd.txt"
capture "$EVIDENCE/captures.txt" "red: prompt" cat "$ANSWERS/21-prompt.txt"
capture "$EVIDENCE/captures.txt" "red: which ipython" cat "$ANSWERS/22-which.txt"
capture "$EVIDENCE/captures.txt" "red: ipython" cat "$ANSWERS/23-ipython.txt"
expect 20-rewritten-after-cd.txt "the cd repaired nothing before the fix" '^0$'
expect 21-prompt.txt "the prompt names the environment twice before the fix" '^\(\(\.venv\) \)'
expect 22-which.txt "ipython is the raw console script before the fix" '^/home/jupydroid/test-123/\.venv/bin/ipython$'
expect 23-ipython.txt "the raw interpreter dies of the refused system call" 'invalid system call|Bad system call'
refuse 23-ipython.txt "the raw interpreter never evaluates the expression" '^42$'

# 3. This tree with the fix: the first `cd` repairs it, with no explicit sync. Two flows, because
# the `cd` and the `42` are two moments the driver owes a frame and a dump, and a dump reads only
# the screen in front of it.
echo "=== 3. the same environment entered by this tree with the fix (green, no sync) ==="
install_build "$APK" "this tree with the fix"
install_helper_probe
capture "$EVIDENCE/captures.txt" "helper probe" in_app "cat $SPACE/pkgs/bin/jupydroid-env"
run_flow "$FLOWS/environment-repairs-after-update-part3a-cd.yaml" "$EVIDENCE"
capture_hierarchy 03a-cd
wait_for_workspace_text "00-cd-done.txt" "done" 300 || fail "the cd step never finished"
pull_answers 30-rewritten-after-cd.txt
pull_answer .jupydroid-env-calls 34-helper-calls.txt
capture "$EVIDENCE/captures.txt" "green: activation after the cd" cat "$ANSWERS/30-rewritten-after-cd.txt"
capture "$EVIDENCE/captures.txt" "green: helper calls at the cd" cat "$ANSWERS/34-helper-calls.txt"
expect 30-rewritten-after-cd.txt "the first cd rewrote the activation, with no sync typed" '^1$'
expect 34-helper-calls.txt "the first cd asked the helper whether anything is stale" '^needs-sync /home/jupydroid/test-123/\.venv$'
expect 34-helper-calls.txt "the first cd synced the stale environment" '^sync /home/jupydroid/test-123/\.venv$'

in_app ": > \"$NOTEBOOK_DIR/.jupydroid-env-calls\""
run_flow "$FLOWS/environment-repairs-after-update-part3b-activate.yaml" "$EVIDENCE"
capture_hierarchy 03b-green
wait_for_workspace_text "00-green-done.txt" "done" 300 || fail "the green run never finished"
pull_answers 31-prompt.txt 32-which.txt 33-ipython.txt
capture "$EVIDENCE/captures.txt" "green: prompt" cat "$ANSWERS/31-prompt.txt"
capture "$EVIDENCE/captures.txt" "green: which ipython" cat "$ANSWERS/32-which.txt"
capture "$EVIDENCE/captures.txt" "green: ipython" cat "$ANSWERS/33-ipython.txt"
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
pull_answer .jupydroid-env-calls 44-helper-calls.txt
capture "$EVIDENCE/captures.txt" "relaunch: prompt" cat "$ANSWERS/41-prompt.txt"
capture "$EVIDENCE/captures.txt" "relaunch: which ipython" cat "$ANSWERS/42-which.txt"
capture "$EVIDENCE/captures.txt" "relaunch: ipython" cat "$ANSWERS/43-ipython.txt"
capture "$EVIDENCE/captures.txt" "relaunch: helper calls at the cd" cat "$ANSWERS/44-helper-calls.txt"
expect 43-ipython.txt "the expression still evaluates after a relaunch" '^42$'
expect 43-ipython.txt "the interpreter still exits cleanly" '^rc=0$'
expect 41-prompt.txt "the prompt still names both once" '^\(\.venv\) \(test-123\) '
expect 42-which.txt "ipython still resolves through the mirror" '^/home/jupydroid/test-123/\.venv/\.jupydroid/bin/ipython$'
expect 44-helper-calls.txt "the relaunched cd asked the helper whether anything is stale" '^needs-sync /home/jupydroid/test-123/\.venv$'
refuse 44-helper-calls.txt "the relaunched cd paid for no sync" '^sync '

{
  echo "== assertions =="
  cat "$ASSERTIONS"
  echo "== exit: $FAILURES failing =="
} | tee "$EVIDENCE/summary.txt"

[ "$FAILURES" -eq 0 ] || fail "$FAILURES assertion(s) failed; see $EVIDENCE/summary.txt"
echo "all assertions passed"
