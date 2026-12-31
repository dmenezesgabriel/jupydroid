#!/usr/bin/env bash
# What a Space's pinned proot lets the guest see: `nproc` and `os.sched_getaffinity(0)` of a process
# the pinning has caught, and where Android puts the Space's proot tree when the app leaves the
# foreground. The frames are the evidence (the terminal draws to a Canvas); the command also writes
# its readings, and the driver reads the file back and fails unless the CPU count is the one asked
# for. A build that pins without rewriting `sched_getaffinity` reads one CPU, which is what
# `--expect-cpus 1` is for.
#
#   nice -n 10 timeout 1800 scripts/proot-affinity-driver.sh [--expect-cpus 8]
#
# Needs an APK built with `:app:assembleDebug`. Upgrades in place, so the app's data survives.
#
# TABLET ONLY (SM-X216B): the pinning is the Space's proot's, and only arm64 ships one.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/reporting-helpers.sh
. "$ROOT/scripts/reporting-helpers.sh"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

EVIDENCE="${EVIDENCE:-$ROOT/evidence/proot-affinity}"
APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
OPEN="$ROOT/.maestro/link2symlink-open.yaml"
COMMAND_FLOW="$ROOT/.maestro/terminal-command.yaml"
EXPECT_CPUS=8


while [ $# -gt 0 ]; do
  case "$1" in
    --expect-cpus)
      [ $# -ge 2 ] || fail "--expect-cpus needs a count; got no value"
      EXPECT_CPUS="$2"
      shift 2
      ;;
    *) fail "unknown argument '$1'; expected --expect-cpus <n>" ;;
  esac
done

MODEL="$("$ADB" shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B | SM-X216B) ;;
  *) fail "refused: this driver must run on the tablet (SM-X216B); this is '$MODEL'" ;;
esac
[ -f "$APK" ] || fail "no APK at $APK: build it with ./gradlew :app:assembleDebug"

require_installed_app
mkdir -p "$EVIDENCE"
mapfile -t DEVICE_ADB < <(device_adb)

in_app() { "${DEVICE_ADB[@]}" shell "run-as $APP sh -c '$1'" | tr -d '\r'; }

# Every process below <pid>, with the CPUs it may run on and the cpuset cgroup holding it: the app
# is moved between cgroups by Android, and a Space's proot tree is a child of the app.
tree_reading() { # tree_reading <label> <app pid>
  local label="$1" root="$2" pids pid
  pids=$("${DEVICE_ADB[@]}" shell "ps -A -o PID,PPID" | tr -d '\r' | awk -v root="$root" '
    NR > 1 { children[$2] = children[$2] " " $1 }
    END {
      queue = root
      while (queue != "") {
        count = split(queue, pids, " ")
        queue = ""
        for (i = 1; i <= count; i++) {
          print pids[i]
          queue = queue children[pids[i]]
        }
      }
    }')
  for pid in $pids; do
    echo "$label pid=$pid cpus=$("${DEVICE_ADB[@]}" shell "sed -n 's/^Cpus_allowed_list:[[:space:]]*//p' /proc/$pid/status" | tr -d '\r') cgroup=$("${DEVICE_ADB[@]}" shell "grep '^3:cpuset' /proc/$pid/cgroup | cut -d: -f3" | tr -d '\r')"
  done
}

cpuset_reading() {
  local app_pid
  app_pid=$("${DEVICE_ADB[@]}" shell pidof "$APP" | tr -d '\r' | cut -d' ' -f1)
  [ -n "$app_pid" ] || fail "the app is not running; open it and run base first"
  tree_reading foreground "$app_pid"
  "${DEVICE_ADB[@]}" shell input keyevent 3
  sleep 3
  tree_reading background "$app_pid"
  "${DEVICE_ADB[@]}" shell am start -n "$APP/.BlueOrbitIcon" >/dev/null
  sleep 3
  tree_reading restored "$app_pid"
}

read_back() { in_app "cat \"$NOTEBOOK_DIR/00-affinity.txt\"" >"$EVIDENCE/00-affinity.txt" 2>&1 || true; }

"${DEVICE_ADB[@]}" shell am force-stop "$APP"
"${DEVICE_ADB[@]}" install --no-incremental -r "$APK" >"$EVIDENCE/install.txt" 2>&1 || fail "the install failed"
"${DEVICE_ADB[@]}" shell "sha256sum $(dirname "$( "${DEVICE_ADB[@]}" shell pm path "$APP" | tr -d '\r' | sed 's/package://' | head -1)")/lib/arm64/libproot.so" \
  | tr -d '\r' >"$EVIDENCE/installed-proot.txt"
run_flow "$OPEN" "$EVIDENCE/open" || fail "the app never reached a terminal"

cpuset_reading >"$EVIDENCE/cpuset.txt" 2>&1 || true

# The guest reads its own affinity after a syscall-heavy loop, so the pinning has caught it by
# then; a fresh process such as the nproc beside it may not be pinned yet.
cat >"$EVIDENCE/affinity_read.py" <<'PY'
import os

for _ in range(2000):
    os.stat("/usr/bin/env")
print("affinity=" + ",".join(str(cpu) for cpu in sorted(os.sched_getaffinity(0))))
PY
"${DEVICE_ADB[@]}" push "$EVIDENCE/affinity_read.py" /data/local/tmp/pb/affinity_read.py >/dev/null
in_app "cp /data/local/tmp/pb/affinity_read.py \"$NOTEBOOK_DIR/affinity_read.py\"" ||
  fail "the Space could not take the reading script"

# shellcheck disable=SC2016 # the Space's shell, not this driver, expands these
AFFINITY_COMMAND='{ nproc; python3 $HOME/affinity_read.py; } 2>&1 | tee $HOME/00-affinity.txt; echo done > $HOME/00-affinity-done.txt'

# shellcheck disable=SC2016 # the command above is the Space's line, handed to the flow whole
run_flow "$COMMAND_FLOW" "$EVIDENCE/command" -e "COMMAND=$AFFINITY_COMMAND" || fail "the reading command failed"
wait_for_workspace_text "00-affinity-done.txt" "done" 900 || fail "the reading command did not finish"
"${DEVICE_ADB[@]}" exec-out screencap -p >"$EVIDENCE/affinity.png"
read_back

CPUS=$(sed -n 's/^affinity=//p' "$EVIDENCE/00-affinity.txt" | awk -F, '{ print NF }')
[ -n "$CPUS" ] || fail "no affinity line in $EVIDENCE/00-affinity.txt"
[ "$CPUS" = "$EXPECT_CPUS" ] ||
  fail "the pinned guest read $CPUS CPUs, expected $EXPECT_CPUS: $(cat "$EVIDENCE/00-affinity.txt")"

echo "$EVIDENCE"
