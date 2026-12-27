#!/usr/bin/env bash
# `ipython` in a project's activated venv, in a Space's terminal - the demo and the measurement
# behind it.
#
# The APK is installed over the one on the tablet, the workspace is reset, and three flows drive
# the real app: make `~/test-123` and its gnu environment; `source .venv/bin/activate` and read the
# prompt, which `ipython` PATH resolves and whether `~/.ipython` is writable; then run `ipython`
# and the probe that names the syscall Android's filter traps. The terminal draws to a Canvas, so
# every answer is typed into the workspace and read back through `run-as`
# (docs/architecture/cross-cutting.md §8.6).
#
#   nice -n 10 timeout 2400 scripts/ipython-in-activated-venv-driver.sh
#
# Build first: ./gradlew :app:assembleDebug. Installs in place (`adb install -r`), so every sign-in
# in the app's other Spaces survives.
#
# TABLET ONLY (SM-X216B): the environment's interpreter is the gnu payload, which only arm64 ships
# a rootfs for, and a cell or interpreter run on x86_64 proves nothing (ADR-0003).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

EVIDENCE="${EVIDENCE_ROOT:-$ROOT/evidence/jd-155}"
FLOWS="$ROOT/.maestro"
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
  "${DEVICE_ADB[@]}" shell uiautomator dump /sdcard/jd-155.xml >/dev/null 2>&1 || true
  "${DEVICE_ADB[@]}" pull /sdcard/jd-155.xml "$EVIDENCE/hierarchy-$label.xml" >/dev/null 2>&1 || true
  "${DEVICE_ADB[@]}" shell rm -f /sdcard/jd-155.xml >/dev/null 2>&1 || true
}

pull_answers() {
  mkdir -p "$ANSWERS"
  local name
  for name in 10-create.txt 20-prompt.txt 20-which.txt 20-ipythondir.txt 21-ipython.txt 22-sigsys.txt; do
    in_app "cat \"$NOTEBOOK_DIR/$name\" 2>/dev/null" >"$ANSWERS/$name" || true
  done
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
[ -f "$APK" ] || fail "no APK at $APK: build it with ./gradlew :app:assembleDebug"

mapfile -t DEVICE_ADB < <(device_adb)
require_installed_app
require_unlocked_device
mkdir -p "$EVIDENCE"
: >"$EVIDENCE/captures.txt"
: >"$ASSERTIONS"

"${DEVICE_ADB[@]}" install --no-incremental -r "$APK" 2>&1 | tr -d '\r' >"$EVIDENCE/install.txt"
reset_notebooks
seed_file "$ROOT/.maestro/fixtures/ipython-sigsys-probe.py" "ipython-sigsys-probe.py"
capture "device" "${DEVICE_ADB[@]}" shell getprop ro.product.model

run_flow "$FLOWS/ipython-in-activated-venv-part1-create.yaml" "$EVIDENCE"
capture_hierarchy 01-created
wait_for_workspace_text "10-create.txt" "create-rc=" 900 || fail "the environment was never created; see $ANSWERS/10-create.txt"
capture "environment creation" "${DEVICE_ADB[@]}" shell "run-as $APP cat $NOTEBOOK_DIR/10-create.txt"

run_flow "$FLOWS/ipython-in-activated-venv-part2-activate.yaml" "$EVIDENCE"
capture_hierarchy 02-activated
wait_for_workspace_text "00-activate-done.txt" "done" 120 || fail "the activation probe never finished"

run_flow "$FLOWS/ipython-in-activated-venv-part3-ipython.yaml" "$EVIDENCE"
capture_hierarchy 03-ipython
wait_for_workspace_text "00-sigsys-done.txt" "done" 300 || fail "the syscall probe never finished"

pull_answers

# The prompt names the environment once: one `(.venv) ` and no doubled pair (CPython 3.12 wrote
# `context.prompt = '(%s) '` and its activate wraps that in another pair).
expect 20-prompt.txt "the prompt names the environment once" '^\(\.venv\) '
refuse 20-prompt.txt "the prompt does not wrap the name twice" '\(\(\.venv\) \)|\(\(\.venv\)\)'
# `ipython` resolves through the environment's wrapper mirror, so the gnu half of the env split
# reaches the glibc interpreter the script starts (ADR-0195, ADR-0166).
expect 20-which.txt "ipython resolves through the wrapper mirror" '^/home/jupydroid/test-123/\.venv/\.jupydroid/bin/ipython$'
# The interpreter can write its own profile directory, so no temp profile is used.
expect 20-ipythondir.txt "the interpreter's own .ipython is a directory it can write" '^/home/jupydroid/\.ipython True True True$'
# The interpreter runs and evaluates, with no seccomp death and no temp-profile warning.
expect 21-ipython.txt "ipython evaluated an expression" '^42$'
expect 21-ipython.txt "ipython exited cleanly" '^rc=0$'
refuse 21-ipython.txt "ipython did not die of the refused system call" 'invalid system call|Bad system call'
refuse 21-ipython.txt "ipython did not fall back to a temp profile" 'not a writable location'
# The refused syscall is named, not guessed: the probe's handler prints the kernel's siginfo.
expect 22-sigsys.txt "the trap is a seccomp trap" 'code=1 '
expect 22-sigsys.txt "the refused syscall is named" 'syscall=[0-9]+ '

{
  echo "== assertions =="
  cat "$ASSERTIONS"
  echo "== exit: $FAILURES failing =="
} | tee "$EVIDENCE/summary.txt"

[ "$FAILURES" -eq 0 ] || fail "$FAILURES assertion(s) failed; see $EVIDENCE/summary.txt"
echo "all assertions passed"
