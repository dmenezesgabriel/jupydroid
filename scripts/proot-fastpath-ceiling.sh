#!/usr/bin/env bash
# **What a preloaded fast lane could buy, measured before it is written.** Counts the syscalls
# proot's own seccomp filter hands to the tracer in each bench case - the set a library answering
# libc calls itself could take away - and measures the round trip one of them costs on this build
# (`stat-loop`). `scripts/proot_syscall_count.py` turns both into each case's ceiling and
# compares it with the gate fixed before this was first run: 1.30 on a case a person waits for.
#
#   nice -n 10 timeout 2400 scripts/proot-fastpath-ceiling.sh [--rebuild]
#
# The counter is a measurement-only build of the shipped tree: `scripts/proot-syscall-count.patch`
# adds a per-syscall counter and dumps it to the file `PROOT_SYSCALL_COUNT` names. It is never part
# of `tools/proot/patches`, so `tools/proot/build.sh` cannot ship it. Everything runs in a copy of
# base's rootfs under /data/local/tmp/pb, as the adb shell user, so the app's Spaces and sign-ins
# are never touched.
#
# TABLET ONLY (SM-X216B): the rootfs, the kernel and interpreters exist only under arm64, and
# `--link2symlink`'s faked links are the ones the app runs.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/reporting-helpers.sh
. "$ROOT/scripts/reporting-helpers.sh"
ADB="${ADB:-$(command -v adb 2>/dev/null || true)}"
[ -n "$ADB" ] || ADB="$HOME/Android/Sdk/platform-tools/adb"
SERIAL="${ANDROID_SERIAL:-}"
PB=/data/local/tmp/pb
EVIDENCE="${EVIDENCE:-$ROOT/evidence/proot-fastpath-ceiling}"
CASE_SCRIPT="$ROOT/scripts/proot-bench-case.sh"
PATCH="$ROOT/scripts/proot-syscall-count.patch"
COUNT_PROOT="$ROOT/build/proot/proot-count.static"
IMAGE="jupydroid-proot:arm64-v8a"
CASES="warm-boot kernel-first-reply import-pandas pip-wheel ls-lR"

device() { "$ADB" -s "$SERIAL" "$@"; }

REBUILD=0
while [ $# -gt 0 ]; do
  case "$1" in
    --rebuild) REBUILD=1; shift ;;
    *) fail "unknown argument '$1'; expected --rebuild" ;;
  esac
done

[ -n "$SERIAL" ] || fail "name the tablet with ANDROID_SERIAL; two devices are often attached"
MODEL="$(device shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B | SM-X216B) ;;
  *) fail "refused: this driver must run on the tablet (SM-X216B); this is '$MODEL'" ;;
esac
[ -f "$PATCH" ] || fail "no counter patch at $PATCH; expected scripts/proot-syscall-count.patch"
[ -f "$ROOT/build/proot/proot.static" ] || fail "no shipped build; run tools/proot/build.sh first"

if [ "$REBUILD" = 1 ] || [ ! -f "$COUNT_PROOT" ]; then
  docker image inspect "$IMAGE" >/dev/null 2>&1 || fail "no $IMAGE; run tools/proot/build.sh once"
  echo "==> building the counting proot for linux/arm64 (needs the arm64 binfmt handler)"
  docker run --rm --platform linux/arm64 -v "$ROOT/scripts:/mnt:ro" -v "$ROOT/build/proot:/out" "$IMAGE" \
    sh -c 'set -e; rm -rf /tmp/count; cp -r /tmp/proot-5.4.0 /tmp/count; cd /tmp/count;
      patch -p1 -s < /mnt/proot-syscall-count.patch;
      rm -rf src-static; cp -r src src-static;
      make -C src-static proot CC=gcc V=1 VERSION=5.4.0 LDFLAGS="-static -ltalloc" >/tmp/count-build.log 2>&1;
      cp src-static/proot /out/proot-count.static'
fi
[ -f "$COUNT_PROOT" ] || fail "the counting build wrote no $COUNT_PROOT"
mkdir -p "$EVIDENCE/counts"
sha256sum "$COUNT_PROOT" >"$EVIDENCE/count-proot.sha256"
"$ROOT/scripts/proot-bench-setup.sh" --candidate "count=$COUNT_PROOT"

# One run per case with the counter variant; the dump is appended, so it starts empty.
for bench_case in $CASES; do
  dump="$PB/tmp/count-$bench_case.counts"
  device shell "rm -f $dump"
  echo "==> counting $bench_case"
  device shell "PROOT_SYSCALL_COUNT=$dump sh $PB/case.sh count $bench_case" >"$EVIDENCE/count-$bench_case.txt" || {
    cat "$EVIDENCE/count-$bench_case.txt" >&2
    fail "the counting run of $bench_case failed"
  }
  device pull "$dump" "$EVIDENCE/counts/$bench_case.counts" >/dev/null || fail "no dump for $bench_case"
done

# The medians the bound is read against, and the per-call round trip, from the same session.
echo "==> the five cases and stat-loop, interleaved, five rounds"
python3 "$ROOT/scripts/proot_bench.py" --variants shipped,shipped-copy \
  --cases "warm-boot,kernel-first-reply,import-pandas,pip-wheel,ls-lR,stat-loop" \
  --rounds 5 --warmup 1 --seed 0 --serial "$SERIAL" --out "$EVIDENCE/bench.tsv" \
  >"$EVIDENCE/bench.txt" 2>"$EVIDENCE/bench-progress.txt"

STAT_LOOP_CALLS="$(sed -n 's/^STAT_LOOP_CALLS=\([0-9]*\)$/\1/p' "$CASE_SCRIPT")"
[ -n "$STAT_LOOP_CALLS" ] || fail "no STAT_LOOP_CALLS in $CASE_SCRIPT; expected STAT_LOOP_CALLS=<n>"

python3 "$ROOT/scripts/proot_syscall_count.py" --counts "$EVIDENCE/counts" \
  --bench "$EVIDENCE/bench.tsv" --variant shipped --stat-loop-calls "$STAT_LOOP_CALLS" \
  --out "$EVIDENCE/ceiling.tsv" >"$EVIDENCE/ceiling.txt" 2>"$EVIDENCE/verdict.txt"
cat "$EVIDENCE/ceiling.txt"
cat "$EVIDENCE/verdict.txt" >&2
echo "$EVIDENCE"
