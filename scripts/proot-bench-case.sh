#!/system/bin/sh
# shellcheck shell=ksh  # Android's /system/bin/sh is mksh, whose `local` the helper functions use
# Runs one benchmark case once under one proot variant, as the adb shell user.
#
#   sh /data/local/tmp/pb/case.sh <variant> <case>
#
# Prints one line: "<ms> <md5 of the output> <max thermal millidegrees> <full|throttled>", or
# "FAIL ..." on stderr and a non-zero exit. The variants are directories under /data/local/tmp/pb/v,
# so the app's Spaces and sign-ins are never read or written. `scripts/proot-bench-setup.sh` pushes
# this file, the rootfs copy and the shipped proot pair.
#
# The app's own command line is the shape of `guest()`: `-r` the Space, `-0`, `-w` the workspace,
# `/dev` and `/proc` bound through, the Space's `dev-shm` over the guest's, and `--link2symlink`
# (`ProotCommand.kt`). Warm-boot and kernel-first-reply time themselves inside the guest, from the
# spawn to the first answer, which is the window the app logs; the other three are wall time around
# the whole proot run, as a person waits for the command.
set -u

B=/data/local/tmp/pb
# shellcheck source=scripts/reporting-helpers.sh
. "$B/reporting-helpers.sh"
V="$B/v/$1"
CASE="$2"
ROOT="$B/rootfs"
# The stat-loop case's call count, read by scripts/proot-fastpath-ceiling.sh so one number has one home.
STAT_LOOP_CALLS=5000

BASE_ENV="HOME=/home/jupydroid TMPDIR=/tmp JUPYTER_RUNTIME_DIR=/tmp/jr JUPYDROID_DEFAULT_KERNEL=python3"
BASE_ENV="$BASE_ENV PATH=/pkgs/bin:/opt/gnu/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
BASE_ENV="$BASE_ENV PYTHONUSERBASE=/pkgs PYTHONDONTWRITEBYTECODE=1 PIP_ONLY_BINARY=:all: PIP_BREAK_SYSTEM_PACKAGES=1"
GNU_ENV="HOME=/home/jupydroid TMPDIR=/tmp JUPYTER_RUNTIME_DIR=/tmp/jr PYTHONDONTWRITEBYTECODE=1 PIP_USER=0"
GNU_ENV="$GNU_ENV PATH=/pkgs-gnu/bin:/pkgs/bin:/opt/gnu/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"
GNU_ENV="$GNU_ENV PYTHONUSERBASE=/pkgs-gnu PROOT_SIGSYS_ENOSYS=1"
GNU_ENV="$GNU_ENV LD_PRELOAD=/usr/lib/aarch64-linux-gnu/libshm_sem_shim.so"

# shellcheck disable=SC2086  # the env assignments are words by design; env(1) splits them
guest() { # guest <env words> <command>
  PROOT_TMP_DIR="$B/tmp" PROOT_LOADER="$V/proot-loader.so" \
    "$V/proot.static" --kill-on-exit --link2symlink -0 -r "$ROOT" \
    -b /dev -b /proc -b "$ROOT/dev-shm:/dev/shm" -w /home/jupydroid \
    /usr/bin/env -i $1 /bin/sh -c "$2"
}

OUT=""
RC=0
WALL_MS=0
now_ms() { awk '{ printf "%d", $1 * 1000 }' /proc/uptime; }
measure() { # measure <env words> <command>
  local start end
  start=$(now_ms)
  OUT=$(guest "$1" "$2" 2>&1)
  RC=$?
  end=$(now_ms)
  WALL_MS=$((end - start))
}

measure_file() { # measure_file <env words> <command> <device out file>
  local start end
  start=$(now_ms)
  guest "$1" "$2" >"$3" 2>&1
  RC=$?
  end=$(now_ms)
  WALL_MS=$((end - start))
}

report() { # report <ms> <hash>
  local temperature maximum current throttle
  temperature=$(cat /sys/class/thermal/thermal_zone*/temp 2>/dev/null | sort -n | tail -1)
  [ -n "$temperature" ] || temperature=0
  maximum=$(cat /sys/devices/system/cpu/cpu7/cpufreq/cpuinfo_max_freq 2>/dev/null || true)
  current=$(cat /sys/devices/system/cpu/cpu7/cpufreq/scaling_max_freq 2>/dev/null || true)
  throttle=full
  if [ -n "$maximum" ] && [ -n "$current" ] && [ "$current" -lt "$maximum" ]; then throttle=throttled; fi
  echo "$1 $2 $temperature $throttle"
}

md5_of() { printf '%s' "$1" | md5sum | cut -d' ' -f1; }

write_warm_boot() {
  cat >"$ROOT/tmp/proot-bench-warm-boot.py" <<'PY'
import glob
import json
import os
import subprocess
import sys
import time
import urllib.request

RUNTIME = "/tmp/jr"
TOKEN = "bench"
os.makedirs(RUNTIME, exist_ok=True)
for name in glob.glob(RUNTIME + "/*"):
    try:
        os.remove(name)
    except OSError:
        pass

COMMAND = [
    sys.executable, "-m", "jupyter_server",
    "--ServerApp.ip=127.0.0.1", "--ServerApp.port=0",
    "--ServerApp.root_dir=/home/jupydroid", "--allow-root",
    "--KernelManager.transport=ipc", "--IdentityProvider.token=" + TOKEN,
    "--ServerApp.log_level=DEBUG", "--no-browser",
    "--ServerApp.shutdown_no_activity_timeout=0",
    "--MappingKernelManager.cull_idle_timeout=0",
    "--MappingKernelManager.default_kernel_name=python3",
    "--FileContentsManager.delete_to_trash=False",
    "--MCPExtensionApp.mcp_port=39001", "--MCPServer.host=127.0.0.1",
]


def port_of() -> int | None:
    for name in glob.glob(RUNTIME + "/jpserver-*.json"):
        try:
            with open(name, encoding="utf-8") as handle:
                port = json.load(handle).get("port")
        except (OSError, ValueError):
            continue
        if port:
            return int(port)
    return None


def status(port: int) -> dict[str, object] | None:
    try:
        url = f"http://127.0.0.1:{port}/api/status?token={TOKEN}"
        with urllib.request.urlopen(url, timeout=2) as response:
            if response.status == 200:
                return json.loads(response.read())
    except OSError:
        return None
    return None


start = time.monotonic()
log = open(RUNTIME + "/server.log", "wb")
process = subprocess.Popen(COMMAND, stdout=log, stderr=subprocess.STDOUT, env=os.environ)
try:
    while time.monotonic() - start < 120:
        bound = port_of()
        body = status(bound) if bound else None
        if body is not None:
            print("BENCH_MS %d" % int((time.monotonic() - start) * 1000))
            print("BENCH_OUT " + json.dumps({"version": body.get("version")}, sort_keys=True))
            sys.exit(0)
        time.sleep(0.02)
    print("TIMEOUT", file=sys.stderr)
    sys.exit(1)
finally:
    process.terminate()
    try:
        process.wait(10)
    except subprocess.TimeoutExpired:
        process.kill()
PY
}

write_kernel() {
  cat >"$ROOT/tmp/proot-bench-kernel.py" <<'PY'
import json
import os
import sys
import time

from jupyter_client.manager import KernelManager

os.makedirs("/tmp/jr", exist_ok=True)
start = time.monotonic()
# TCP, not the app's IPC: the shell domain cannot bind a Unix socket under /data/local/tmp
# (measured EPERM under proot), and the kernel's start-to-first-reply is what this case times.
manager = KernelManager(kernel_name="python3")
manager.start_kernel()
client = manager.client()
client.start_channels()
try:
    client.wait_for_ready(timeout=180)
    client.execute("1+1")
    reply = client.get_shell_msg(timeout=180)
    print("BENCH_MS %d" % int((time.monotonic() - start) * 1000))
    print("BENCH_OUT " + json.dumps({"status": reply["content"].get("status")}, sort_keys=True))
finally:
    client.stop_channels()
    manager.shutdown_kernel(now=True)
PY
}

inner_ms() { printf '%s\n' "$OUT" | sed -n 's/^BENCH_MS //p' | head -1; }
inner_hash() { printf '%s\n' "$OUT" | sed -n 's/^BENCH_OUT //p' | head -1; }

case "$CASE" in
  import-pandas)
    measure "$GNU_ENV" "/opt/gnu/python/bin/python3.12 -c 'import pandas; print(pandas.__version__)'"
    [ "$RC" = 0 ] || fail "import-pandas rc=$RC: $OUT"
    report "$WALL_MS" "$(md5_of "$OUT")"
    ;;
  ls-lR)
    LISTING="$ROOT/tmp/bench-ls.out"
    measure_file "$BASE_ENV" "ls -lR /usr/lib/python3.12/site-packages" "$LISTING"
    [ "$RC" = 0 ] || fail "ls-lR rc=$RC: $(tail -3 "$LISTING")"
    report "$WALL_MS" "$(sort "$LISTING" | md5sum | cut -d' ' -f1)"
    ;;
  pip-wheel)
    measure "$GNU_ENV" "rm -rf /tmp/bench-target; mkdir -p /tmp/bench-target; /opt/gnu/python/bin/python3.12 -m pip install --no-index --no-deps --no-compile --disable-pip-version-check --target /tmp/bench-target /bench/tabulate-0.9.0-py3-none-any.whl >/tmp/bench-pip.log 2>&1; rc=\$?; find /tmp/bench-target -type f | sort | xargs sha256sum | sha256sum; exit \$rc"
    [ "$RC" = 0 ] || fail "pip-wheel rc=$RC: $(cat "$ROOT/tmp/bench-pip.log" 2>/dev/null | tail -3)"
    report "$WALL_MS" "$(md5_of "$OUT")"
    ;;
  stat-loop)
    # What one trapped stat() costs on this build: STAT_LOOP_CALLS os.stat calls on one file, timed
    # inside the guest so the interpreter's own start is not counted as a call, so the report's
    # ms / STAT_LOOP_CALLS is the round trip a preloaded library answering the call itself would
    # save. The digest is the count alone, because the timing differs every run and
    # `scripts/proot_bench.py` reads a differing digest as a correctness failure.
    # `scripts/proot-fastpath-ceiling.sh` reads STAT_LOOP_CALLS out of this file, so the two agree.
    measure "$BASE_ENV" "/usr/bin/python3 -c 'import os, time; p=\"/usr/lib/python3.12/site-packages/pip/__init__.py\"; n=$STAT_LOOP_CALLS; t=time.perf_counter(); [os.stat(p) for _ in range(n)]; print(\"STATS\", n); print(\"STAT_LOOP_MS\", (time.perf_counter() - t) * 1000)'"
    [ "$RC" = 0 ] || fail "stat-loop rc=$RC: $OUT"
    inner=$(printf '%s\n' "$OUT" | sed -n 's/^STAT_LOOP_MS //p')
    [ -n "$inner" ] || fail "stat-loop printed no STAT_LOOP_MS: $OUT"
    report "$(awk -v ms="$inner" 'BEGIN { printf "%d", ms }')" "$(md5_of "$(printf '%s\n' "$OUT" | sed -n 's/^\(STATS [0-9]*\).*/\1/p')")"
    ;;
  warm-boot)
    write_warm_boot
    measure "$BASE_ENV" "/usr/bin/python3 /tmp/proot-bench-warm-boot.py"
    [ "$RC" = 0 ] || fail "warm-boot rc=$RC: $(printf '%s' "$OUT" | tail -3)"
    report "$(inner_ms)" "$(md5_of "$(inner_hash)")"
    ;;
  kernel-first-reply)
    write_kernel
    measure "$BASE_ENV" "/usr/bin/python3 /tmp/proot-bench-kernel.py"
    [ "$RC" = 0 ] || fail "kernel-first-reply rc=$RC: $(printf '%s' "$OUT" | tail -3)"
    report "$(inner_ms)" "$(md5_of "$(inner_hash)")"
    ;;
  parallel-hash)
    # Four CPU-bound guests at once: the guard against pinning that serialises work the tracer
    # does not touch. The files are made once, outside the timed region, so only the hashing is
    # measured; every file holds zeros, so the digest is the same on both variants.
    for index in 1 2 3 4; do
      [ -f "$ROOT/tmp/bench-par-$index" ] ||
        dd if=/dev/zero of="$ROOT/tmp/bench-par-$index" bs=1M count=32 2>/dev/null
    done
    measure "$BASE_ENV" "for file in /tmp/bench-par-1 /tmp/bench-par-2 /tmp/bench-par-3 /tmp/bench-par-4; do /usr/bin/md5sum \$file & done; wait"
    [ "$RC" = 0 ] || fail "parallel-hash rc=$RC: $OUT"
    report "$WALL_MS" "$(md5_of "$(printf '%s\n' "$OUT" | awk '{print $1}' | sort | tr '\n' ' ')")"
    ;;
  *)
    fail "unknown case '$CASE'; expected warm-boot, kernel-first-reply, import-pandas, pip-wheel, ls-lR, stat-loop or parallel-hash"
    ;;
esac
