#!/usr/bin/env bash
# The item's demo: three cycles of Run -> open a notebook -> run a cell -> back to the Spaces
# home -> Stop, reading `ps` for the Space's `pylsp` at each step - then one mid-run close.
#
#   scripts/language-server-lifetime-driver.sh
#
# What each cycle proves:
#   1 after the run      a real `pylsp` is alive (the diagnostic on the never-run name came from
#                        it, not from the kernel);
#   2 after the back     the notebook's last close ended `pylsp`, while `jupyter_server` still
#                        runs - the notebook-lifetime half;
#   3 after the Stop     neither server nor `pylsp` remains - the end state the item names.
#
# The mid-run close is the path where the run outlives its screen: a cell sleeps for a minute,
# the notebook is closed while it runs (which stops `pylsp`), and the ps readings are taken after
# the close and again after the cell's own end, when the retained run's checkpoint lands. A
# document sync left running on the kernel's scope would start a fresh `pylsp` there.
#
# Reaching the home already clears the notebook, so the Stop's own kill is the code path held by
# `SpacesViewModelRunStopTest.stopEndsTheSpacesLanguageServerToo` and by the real-process
# `StdioLanguageServerDeviceTest#stop_endsTheRealPylspProcess`; this driver proves the count.
#
# TABLET ONLY (SM-X216B): the flows assert `ran in` and a `pylsp` diagnostic, and on x86_64 the app
# falls back to `FakeKernelGateway` - no kernel session opens and no `pylsp` ever runs.
#
# NOT A SUITE FLOW: three cold kernel starts, and it wipes base's workspace.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"
# shellcheck source=scripts/device-evidence.sh
. "$ROOT/scripts/device-evidence.sh"

MODEL="$("$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B|SM-X216B) ;;
  *) echo "refused: this driver must run on the tablet (SM-X216B); this is '$MODEL'"; exit 1 ;;
esac

EVIDENCE="${EVIDENCE:-$ROOT/evidence/language-server-lifetime}"
mkdir -p "$EVIDENCE"

# Read before anything changes and put back on every exit - a failed run restores too.
ORIGINAL_ROTATION="$("$ADB" shell settings get system user_rotation | tr -d '\r')"
ORIGINAL_ACCELEROMETER="$("$ADB" shell settings get system accelerometer_rotation | tr -d '\r')"
ORIGINAL_FONT_SCALE="$("$ADB" shell settings get system font_scale | tr -d '\r')"

# shellcheck disable=SC2329 # invoked by the EXIT trap below
restore_device() {
  "$ADB" shell settings put system user_rotation "$ORIGINAL_ROTATION" >/dev/null 2>&1 || true
  "$ADB" shell settings put system accelerometer_rotation "$ORIGINAL_ACCELEROMETER" >/dev/null 2>&1 || true
  "$ADB" shell settings put system font_scale "$ORIGINAL_FONT_SCALE" >/dev/null 2>&1 || true
}
trap restore_device EXIT

# The Space's language server: the proot tracer names the script and the guest carries it.
pylsp_lines() {
  "$ADB" shell "ps -A -o PID,PPID,RSS,CMDLINE" 2>/dev/null | grep 'pylsp' | grep -v grep || true
}

# Base's `jupyter_server`: the proot tracer names the Space root and `-m jupyter_server`.
server_lines() {
  "$ADB" shell "ps -A -o PID,PPID,RSS,CMDLINE" 2>/dev/null |
    grep -- 'files/spaces/base' | grep -- '-m jupyter_server' | grep -v grep || true
}

capture_lifetime_state() { # capture_lifetime_state <dir> <label>
  local dir="$1" label="$2"
  "$ADB" shell ps -A -o PID,PPID,RSS,CMDLINE >"$dir/ps-$label.txt" 2>/dev/null || true
  dump_hierarchy "$dir/ui-$label.xml" || true
  "$ADB" logcat -d -s JupydroidSpace >"$dir/logcat-$label.txt" 2>&1 || true
}

count_lines() { printf '%s' "$1" | grep -c . || true; }

wait_for_no_pylsp() { # wait_for_no_pylsp <seconds>
  local seconds="$1" i
  for ((i = 0; i < seconds; i++)); do
    [ -z "$(pylsp_lines)" ] && return 0
    sleep 1
  done
  return 1
}

wait_for_pylsp() { # wait_for_pylsp <seconds>
  local seconds="$1" i
  for ((i = 0; i < seconds; i++)); do
    [ -n "$(pylsp_lines)" ] && return 0
    sleep 1
  done
  return 1
}

expect_pylsp() { # expect_pylsp <dir> <label>
  local dir="$1" label="$2" lines
  if ! wait_for_pylsp 60; then
    echo "no pylsp $label - the run did not start the language server" >&2
    capture_lifetime_state "$dir" failed-no-pylsp
    exit 1
  fi
  lines="$(pylsp_lines)"
  printf '%s\n' "$lines" >"$dir/pylsp-$label.txt"
  echo "pylsp alive $label: $(count_lines "$lines") process(es)"
}

expect_no_pylsp() { # expect_no_pylsp <dir> <label>
  local dir="$1" label="$2"
  if ! wait_for_no_pylsp 30; then
    echo "pylsp still running $label - the language server outlived its last user" >&2
    capture_lifetime_state "$dir" failed-pylsp-still-running
    exit 1
  fi
  echo "no pylsp $label"
}

expect_server() { # expect_server <dir> <expected> <label>
  local dir="$1" expected="$2" label="$3" seen
  seen="$(count_lines "$(server_lines)")"
  if [ "$seen" != "$expected" ]; then
    echo "expected $expected jupyter_server(s) $label, saw $seen" >&2
    capture_lifetime_state "$dir" "failed-server-$label"
    exit 1
  fi
  echo "$seen jupyter_server(s) $label"
}

for cycle in 1 2 3; do
  out="$EVIDENCE/cycle-$cycle"
  mkdir -p "$out"
  # A fresh notebook per cycle: its `ran in` output cannot be a persisted one, so the run that
  # opens the kernel - and the diagnostics watch that starts pylsp - is this cycle's.
  reset_notebooks
  seed_notebook "$ROOT/.maestro/fixtures/diagnostics.ipynb" "Lifetime"
  echo "=== cycle $cycle: open the notebook and run its cell"
  run_flow "$ROOT/.maestro/language-server-lifetime-open-and-run.yaml" "$out/01-open-and-run" || exit 1
  capture_lifetime_state "$out" after-run
  expect_pylsp "$out" after-the-run

  echo "=== cycle $cycle: leave the notebook for the Spaces home"
  run_flow "$ROOT/.maestro/language-server-lifetime-back-to-home.yaml" "$out/02-back-to-home" || exit 1
  capture_lifetime_state "$out" after-back
  expect_no_pylsp "$out" after-the-notebook-closed
  expect_server "$out" 1 after-the-notebook-closed

  echo "=== cycle $cycle: Stop Base"
  run_flow "$ROOT/.maestro/language-server-lifetime-stop.yaml" "$out/03-stop" || exit 1
  capture_lifetime_state "$out" after-stop
  expect_no_pylsp "$out" after-Stop
  expect_server "$out" 0 after-Stop
done

echo "Three cycles: the notebook's last close ended pylsp while its server ran, and each Stop left"
echo "neither a server nor a pylsp."

# --- the run that outlives the notebook's close ------------------------------------------------
mid="$EVIDENCE/mid-run"
mkdir -p "$mid"
reset_notebooks
seed_notebook "$ROOT/.maestro/fixtures/mid-run-close.ipynb" "MidRun"
echo "=== mid-run close: run a cell, then close its notebook while it runs"
run_flow "$ROOT/.maestro/language-server-lifetime-mid-run.yaml" "$mid/01-open-run-close" || exit 1
capture_lifetime_state "$mid" after-the-close
expect_no_pylsp "$mid" after-the-notebook-closed-mid-run
expect_server "$mid" 1 after-the-notebook-closed-mid-run

echo "=== mid-run close: wait for the cell's own end, when the retained run checkpoints"
sleep 90
capture_lifetime_state "$mid" after-the-drain
expect_no_pylsp "$mid" after-the-run-drained
expect_server "$mid" 1 after-the-run-drained

echo "=== mid-run close: Stop Base"
run_flow "$ROOT/.maestro/language-server-lifetime-stop.yaml" "$mid/02-stop" || exit 1
capture_lifetime_state "$mid" after-stop
expect_no_pylsp "$mid" after-Stop
expect_server "$mid" 0 after-Stop

echo "Three cycles and one mid-run close: no close left a pylsp behind, and the run that outlived"
echo "its notebook started none when it ended. Evidence is in $EVIDENCE."
