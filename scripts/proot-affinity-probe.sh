#!/system/bin/sh
# shellcheck shell=ksh  # Android's /system/bin/sh is mksh, whose `local` the helper functions use
# Where one proot variant puts the tracer and its syscall-heavy tracees, as the adb shell user.
#
#   sh /data/local/tmp/pb/affinity-probe.sh <variant>
#
# Two guest programs run under the variant: one that stops often and then computes for long, and
# one that sets its own affinity.  Every 100 ms the probe records each process's Cpus_allowed_list.
# Prints the record `scripts/proot_affinity_probe.py` reads; `FAIL ...` on stderr and a non-zero
# exit when a guest never came up.  The variants are directories under /data/local/tmp/pb/v, so
# the app's Spaces and sign-ins are never read or written.
#
# A cgroup cpuset, which is what Android changes when it moves an app to the background, cannot be
# made from the shell user without root: `taskset` only writes the per-process mask, and proot puts
# its own back.  The app's real transition is measured through the app, by reading the Space's
# proot tree while the app is backgrounded.
set -u

B=/data/local/tmp/pb
# shellcheck source=scripts/reporting-helpers.sh
. "$B/reporting-helpers.sh"
V="$B/v/$1"
ROOT="$B/rootfs"
TMP="$B/tmp"
GUEST_DIR="$ROOT/tmp"

# Every process below <pid>, breadth first, from one snapshot of the process table.
tracees_of() { # tracees_of <pid>
  ps -A -o PID,PPID | awk -v root="$1" '
    NR > 1 { children[$2] = children[$2] " " $1 }
    END {
      queue = children[root]
      while (queue != "") {
        count = split(queue, pids, " ")
        queue = ""
        for (i = 1; i <= count; i++) {
          print pids[i]
          queue = queue children[pids[i]]
        }
      }
    }'
}

mask_of() { # mask_of <pid>
  sed -n 's/^Cpus_allowed_list:[[:space:]]*//p' "/proc/$1/status" 2>/dev/null
}

sample_phase() { # sample_phase <phase> <tenths of a second>
  local phase="$1" left="$2" tracees pid mask
  while [ "$left" -gt 0 ]; do
    tracees=$(tracees_of "$proot_pid")
    for pid in "$proot_pid" $tracees; do
      mask=$(mask_of "$pid")
      [ -n "$mask" ] && echo "SAMPLE $phase $pid $mask"
    done
    left=$((left - 1))
    sleep 0.1
  done
}

start_guest() { # start_guest <guest path> <log>
  PROOT_TMP_DIR="$TMP" PROOT_LOADER="$V/proot-loader.so" \
    "$V/proot.static" --kill-on-exit --link2symlink -0 -r "$ROOT" \
    -b /dev -b /proc -b "$ROOT/dev-shm:/dev/shm" -w / \
    /usr/bin/python3 "$1" >"$2" 2>&1 &
  proot_pid=$!
}

wait_for_tracee() { # wait_for_tracee <seconds>
  local left
  left=$(($1 * 10))
  while [ -z "$(tracees_of "$proot_pid")" ] && [ "$left" -gt 0 ]; do
    sleep 0.1
    left=$((left - 1))
  done
  [ -n "$(tracees_of "$proot_pid")" ] || fail "variant $V started no tracee; $(tail -3 "$TMP/affinity-busy.log" 2>/dev/null)"
}

finish_guest() { # finish_guest <log> <label> <seconds>
  local left tracees pid
  left=$(($3 * 10))
  while kill -0 "$proot_pid" 2>/dev/null && [ "$left" -gt 0 ]; do
    sleep 0.1
    left=$((left - 1))
  done
  if kill -0 "$proot_pid" 2>/dev/null; then
    echo "GUEST_$2 TIMEOUT"
    tracees=$(tracees_of "$proot_pid")
    for pid in $tracees; do kill -9 "$pid" 2>/dev/null || true; done
    kill -9 "$proot_pid" 2>/dev/null || true
  fi
  sed "s/^/GUEST_$2 /" "$1" 2>/dev/null
}

# shellcheck disable=SC2329  # invoked by the EXIT trap below, which ShellCheck does not follow
stop_tree() {
  local tracees pid
  [ -n "${proot_pid:-}" ] || return 0
  tracees=$(tracees_of "$proot_pid")
  for pid in $tracees; do kill -9 "$pid" 2>/dev/null || true; done
  kill -9 "$proot_pid" 2>/dev/null || true
}
trap stop_tree EXIT

mkdir -p "$TMP" "$GUEST_DIR"
chmod 755 "$V/proot.static" "$V/proot-loader.so" 2>/dev/null

cat >"$GUEST_DIR/affinity-busy.py" <<'PY'
import os
import time

PATH = "/usr/lib/python3.12/site-packages/jupyter_server/__init__.py"
for _ in range(20000):
    os.stat(PATH)
print("AFFINITY_BUSY", ",".join(str(cpu) for cpu in sorted(os.sched_getaffinity(0))), flush=True)
time.sleep(0.4)
for _ in range(3):
    sum(range(30000000))
print("COMPUTE_DONE", flush=True)
time.sleep(1.2)
PY

cat >"$GUEST_DIR/affinity-guest.py" <<'PY'
import os
import time

PATH = "/usr/lib/python3.12/site-packages/jupyter_server/__init__.py"
os.sched_setaffinity(0, {2})
for _ in range(1000):
    os.stat(PATH)
print("AFFINITY_GUEST", ",".join(str(cpu) for cpu in sorted(os.sched_getaffinity(0))), flush=True)
time.sleep(0.8)
PY

for cpu_dir in /sys/devices/system/cpu/cpu[0-9]*; do
  echo "CAPACITY ${cpu_dir##*/cpu} $(cat "$cpu_dir/cpu_capacity" 2>/dev/null || echo 0)"
done

# A guest that stops often has to join the tracer; the whole run is sampled while it does.
start_guest /tmp/affinity-busy.py "$TMP/affinity-busy.log"
wait_for_tracee 5
echo "PROOT $proot_pid"
sample_phase busy 60
finish_guest "$TMP/affinity-busy.log" A 5

# A guest's own sched_setaffinity() is the guest's, not the pinning's.
start_guest /tmp/affinity-guest.py "$TMP/affinity-guest.log"
wait_for_tracee 5
echo "PROOT $proot_pid"
sample_phase guest 30
finish_guest "$TMP/affinity-guest.log" B 5

rm -f "$GUEST_DIR/affinity-busy.py" "$GUEST_DIR/affinity-guest.py"
echo "END"
exit 0
