#!/usr/bin/env bash
# Stands up the proot benchmark under /data/local/tmp/pb: one copy of base's rootfs, the shipped
# proot pair as one variant, the case script, the orphan, link and affinity probes and one wheel.
# Nothing in the app's Spaces or sign-ins is written; the app is force-stopped only so the rootfs
# copy is quiescent.
#
#   nice -n 10 timeout 1800 scripts/proot-bench-setup.sh [--force] [--candidate NAME=PATH]...
#
# `--candidate` stages another built proot.static (for example the build before a patch) beside the
# shipped pair as `v/NAME`, so an A/B run can hold the old and the new build at once. It is
# repeatable, and each name is what `scripts/proot_bench.py --variants` takes.
#
# TABLET ONLY (SM-X216B): the rootfs, the kernel and the interpreters exist only under arm64.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/reporting-helpers.sh
. "$ROOT/scripts/reporting-helpers.sh"
ADB="${ADB:-$(command -v adb 2>/dev/null || true)}"
[ -n "$ADB" ] || ADB="$HOME/Android/Sdk/platform-tools/adb"
SERIAL="${ANDROID_SERIAL:-}"
PB=/data/local/tmp/pb
WHEEL_URL="https://files.pythonhosted.org/packages/40/44/4a5f08c96eb108af5cb50b41f76142f0afa346dfa99d5296fe7202a11854/tabulate-0.9.0-py3-none-any.whl"
WHEEL_SHA256="024ca478df22e9340661486f85298cff5f6dcdba14f3813e8830015b9ed1948f"
STAGE="$ROOT/build/proot-bench"

device() { "$ADB" ${SERIAL:+-s "$SERIAL"} "$@"; }

FORCE=0
CANDIDATES=""
while [ $# -gt 0 ]; do
  case "$1" in
    --force) FORCE=1; shift ;;
    --candidate)
      [ $# -ge 2 ] || fail "--candidate needs NAME=PATH, for example before=build/proot/proot.static; got no value"
      CANDIDATES="$CANDIDATES $2"
      shift 2
      ;;
    *) fail "unknown argument '$1'; expected --force or --candidate NAME=PATH" ;;
  esac
done

[ -n "$SERIAL" ] || fail "name the tablet with ANDROID_SERIAL; two devices are often attached"
MODEL="$(device shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B | SM-X216B) ;;
  *) fail "refused: this setup must run on the tablet (SM-X216B); this is '$MODEL'" ;;
esac

PROOT="$ROOT/build/proot/proot.static"
[ -f "$PROOT" ] || fail "no $PROOT - run tools/proot/build.sh first"
sha256sum "$PROOT" >/dev/null

device shell "mkdir -p $PB/rootfs $PB/v $PB/tmp"
if [ "$FORCE" = 1 ] || ! device shell "test -e $PB/rootfs/usr/bin/python3"; then
  device shell "rm -rf $PB/rootfs && mkdir -p $PB/rootfs"
  device shell am force-stop com.jupydroid.app
  echo "==> copying base's rootfs (692 MiB) to $PB/rootfs"
  # Sockets in the Space's run/ and dev-shm/ cannot be archived; they are not part of the bench.
  device shell "run-as com.jupydroid.app sh -c 'cd files/spaces/base && tar -cf - --exclude=./run --exclude=./dev-shm --exclude=./tmp .'" \
    | device shell "tar -xf - -C $PB/rootfs" || true
  for path in usr/bin/python3 opt/gnu/python/bin/python3.12 usr/lib/python3.12/site-packages/jupyter_server; do
    device shell "test -e $PB/rootfs/$path" || fail "the rootfs copy is missing $path"
  done
fi
device shell "rm -rf $PB/rootfs/run $PB/rootfs/tmp $PB/rootfs/dev-shm $PB/rootfs/bench; mkdir -p $PB/rootfs/run $PB/rootfs/tmp $PB/rootfs/dev-shm $PB/rootfs/bench"

mkdir -p "$STAGE/pair"
python3 "$ROOT/scripts/stage_proot_patched.py" "$PROOT" "$STAGE/pair" >/dev/null
device push "$STAGE/pair/libproot.so" "$PB/v/shipped/proot.static" >/dev/null
device push "$STAGE/pair/libproot-loader.so" "$PB/v/shipped/proot-loader.so" >/dev/null
device shell "rm -rf $PB/v/shipped-copy && cp -r $PB/v/shipped $PB/v/shipped-copy"
for candidate in $CANDIDATES; do
  name="${candidate%%=*}"
  path="${candidate#*=}"
  case "$name" in
    "" | *[!a-z0-9-]*) fail "candidate name '$name' must be lowercase letters, digits and '-'" ;;
  esac
  [ -f "$path" ] || fail "candidate '$name' names no file: '$path' is missing"
  mkdir -p "$STAGE/$name"
  python3 "$ROOT/scripts/stage_proot_patched.py" "$path" "$STAGE/$name" >/dev/null
  device shell "rm -rf $PB/v/$name"
  device push "$STAGE/$name/libproot.so" "$PB/v/$name/proot.static" >/dev/null
  device push "$STAGE/$name/libproot-loader.so" "$PB/v/$name/proot-loader.so" >/dev/null
done
device shell "chmod 755 $PB/v/*/proot.static $PB/v/*/proot-loader.so"
device push "$ROOT/scripts/proot-bench-case.sh" "$PB/case.sh" >/dev/null
device push "$ROOT/scripts/proot-orphan-probe.sh" "$PB/orphan-probe.sh" >/dev/null
device push "$ROOT/scripts/proot-link-probe.sh" "$PB/link-probe.sh" >/dev/null
device push "$ROOT/scripts/proot-affinity-probe.sh" "$PB/affinity-probe.sh" >/dev/null
device push "$ROOT/scripts/reporting-helpers.sh" "$PB/reporting-helpers.sh" >/dev/null
device shell "chmod 755 $PB/case.sh $PB/orphan-probe.sh $PB/link-probe.sh $PB/affinity-probe.sh"

if [ ! -f "$STAGE/$(basename "$WHEEL_URL")" ] ||
  ! (cd "$STAGE" && echo "$WHEEL_SHA256  $(basename "$WHEEL_URL")" | sha256sum -c - >/dev/null 2>&1); then
  mkdir -p "$STAGE"
  curl -fsSL -o "$STAGE/$(basename "$WHEEL_URL")" "$WHEEL_URL"
fi
(cd "$STAGE" && echo "$WHEEL_SHA256  $(basename "$WHEEL_URL")" | sha256sum -c -) >/dev/null
device push "$STAGE/$(basename "$WHEEL_URL")" "$PB/rootfs/bench/$(basename "$WHEEL_URL")" >/dev/null

# The variant the app ships is the ELF in its nativeLibraryDir, not a remembered build: the pair
# staged above must be that one, or the A/B compares two builds and calls it a speedup.
apk="$(device shell pm path com.jupydroid.app | tr -d '\r' | sed 's/package://' | head -1)"
installed="$(device shell "sha256sum $(dirname "$apk")/lib/arm64/libproot.so" | cut -d' ' -f1 | tr -d '\r')"
built="$(sha256sum "$PROOT" | cut -d' ' -f1)"
[ "$installed" = "$built" ] ||
  fail "the installed libproot.so is $installed but $PROOT is $built - install this build first"

echo "ready: $PB (variants: shipped, shipped-copy$(for candidate in $CANDIDATES; do printf ', %s' "${candidate%%=*}"; done)); run"
echo "  python3 scripts/proot_bench.py --variants shipped,shipped-copy --rounds 5"
