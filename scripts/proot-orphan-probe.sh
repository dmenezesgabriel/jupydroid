#!/system/bin/sh
# shellcheck shell=ksh  # Android's /system/bin/sh is mksh, whose `local` the helper functions use
# What one proot variant leaves behind when it is SIGKILLed, as the adb shell user.
#
#   sh /data/local/tmp/pb/orphan-probe.sh <variant>
#
# Starts the variant running a shell that waits on a child, records every process the variant
# traces, SIGKILLs it - what Android's phantom-process killer and the kernel's OOM killer do to a
# single process of an app - then samples each tracee twice, a second apart. Prints the record
# `scripts/proot_orphan_probe.py` reads; `FAIL ...` on stderr and a non-zero exit when the guest
# never came up. The variants are directories under /data/local/tmp/pb/v, so the app's Spaces and
# sign-ins are never read or written. `scripts/proot-bench-setup.sh` pushes this file beside them.
#
# The proot argv is the shape of `guest()` in `scripts/proot-bench-case.sh`: the app's own
# arguments, `--kill-on-exit` included, so the sweep that option runs from proot's atexit is
# proven not to cover a SIGKILL either.
set -u

B=/data/local/tmp/pb
# shellcheck source=scripts/reporting-helpers.sh
. "$B/reporting-helpers.sh"
V="$B/v/$1"
ROOT="$B/rootfs"
TMP="$B/tmp"
LOG="$TMP/orphan-probe.log"

now_ms() { awk '{ printf "%d", $1 * 1000 }' /proc/uptime; }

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

# One tracee's state and CPU ticks, from the fields after the parenthesised name.
sample() { # sample <index> <pid list>
  local index="$1" pids="$2" fields pid
  for pid in $pids; do
    [ -e "/proc/$pid/stat" ] || continue
    fields=$(sed 's/.*) //' "/proc/$pid/stat")
    echo "SAMPLE $index $pid $(echo "$fields" | awk '{ print $1 }') $(echo "$fields" | awk '{ print $12 + $13 }')"
  done
}

mkdir -p "$TMP"
chmod 755 "$V/proot.static" "$V/proot-loader.so" 2>/dev/null

PROOT_TMP_DIR="$TMP" PROOT_LOADER="$V/proot-loader.so" \
  "$V/proot.static" --kill-on-exit --link2symlink -0 -r "$ROOT" \
  -b /dev -b /proc -b "$ROOT/dev-shm:/dev/shm" -w / \
  /bin/sh -c '/bin/sleep 1 & wait' >"$LOG" 2>&1 &
proot_pid=$!

# The guest's shell has to be waiting on its child before the kill, or there is nothing to orphan.
tracees=$(tracees_of "$proot_pid")
waited=0
while [ -z "$tracees" ] && [ "$waited" -lt 100 ]; do
  sleep 0.1
  waited=$((waited + 1))
  tracees=$(tracees_of "$proot_pid")
done
[ -n "$tracees" ] || fail "variant $1 started no tracee; $LOG says: $(tail -3 "$LOG" 2>/dev/null)"
sleep 0.3

echo "CLK_TCK $(getconf CLK_TCK)"
echo "PROOT $proot_pid"
for pid in $tracees; do echo "TRACEE $pid"; done

kill -9 "$proot_pid"
echo "KILL $proot_pid"
wait "$proot_pid" 2>/dev/null
sleep 0.2

start=$(now_ms)
sample 0 "$tracees"
# The child is still alive at the first sample; two and a half seconds later it has exited, its
# parent has no tracer to answer its wait4, and both belong to what the kill left behind.
sleep 2.5
end=$(now_ms)
sample 1 "$tracees"

echo "WALL_MS $((end - start))"
echo "END"

# Leave the device as found: nothing this probe started keeps running. A tracee the kernel already
# took is a failed kill, which is the green case, so the exit status is the record's alone.
for pid in $tracees; do kill -9 "$pid" 2>/dev/null || true; done
exit 0
