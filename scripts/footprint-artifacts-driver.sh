#!/usr/bin/env bash
# J4's payload half, read on the host from the artifacts the install devices carry: the built debug
# APK, the built unsigned release APK and the installed release APK through `read_apk_payload.py`;
# the rootfs blobs the installed APK ships through `read_rootfs_payload.py`; the assets tree, the
# release's minify flag, `dumpsys diskstats` and `read_app_storage.py`.
#
#   ANDROID_SERIAL=<serial> scripts/footprint-artifacts-driver.sh <label>
#
# The built APKs must exist first: `:app:assembleDebug` and `:app:assembleRelease`. The installed
# APK is pulled because the release is not debuggable and `run-as` cannot read it (the APK itself is
# world-readable), and the rootfs blobs are extracted from that pulled APK so the reading is of what
# shipped, not of a working-tree asset that may have moved since the tag.
#
# A measurement, not a gate. The output stays under the local evidence root and is never committed.
# NOT A SUITE FLOW: it needs a required positional argument that names its mode or evidence.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/device-reads.sh
. "$ROOT/scripts/device-reads.sh"
# shellcheck source=scripts/reporting-helpers.sh
. "$ROOT/scripts/reporting-helpers.sh"
ADB="${ADB:-$(command -v adb 2> /dev/null || true)}"
[ -n "$ADB" ] || ADB="$HOME/Android/Sdk/platform-tools/adb"
APP="com.jupydroid.app"
LABEL="${1:-}"

[ -n "$LABEL" ] || { echo "usage: $0 <label>" >&2; exit 2; }

ADB_DEVICE=("$ADB")
[ -z "${ANDROID_SERIAL:-}" ] || ADB_DEVICE+=(-s "$ANDROID_SERIAL")

DEBUG_APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
RELEASE_APK="$ROOT/app/build/outputs/apk/release/app-release-unsigned.apk"
[ -f "$DEBUG_APK" ] || fail "no debug APK at $DEBUG_APK; expected ':app:assembleDebug' to have built it"
[ -f "$RELEASE_APK" ] || fail "no release APK at $RELEASE_APK; expected ':app:assembleRelease' to have built it"

SERIAL="$("${ADB_DEVICE[@]}" get-serialno | tr -d '\r')"
OUT="${EVIDENCE_ROOT:-$ROOT/evidence/footprint}/artifacts-$SERIAL-$LABEL"
mkdir -p "$OUT/apk" "$OUT/rootfs"

{
  echo "serial=$SERIAL"
  adb_shell getprop ro.product.model
  adb_shell getprop ro.product.cpu.abi
  adb_shell getprop ro.build.version.sdk
  adb_shell getprop ro.build.type
  echo "commit=$(git -C "$ROOT" rev-parse HEAD)"
} | tr -d '\r' > "$OUT/device.txt"

APP_PATH="$(adb_shell pm path "$APP" | sed -n '1s/^package://p' | tr -d '\r')"
[ -n "$APP_PATH" ] || fail "$APP is not installed on $SERIAL; expected a package path from pm"
INSTALLED_APK="$OUT/apk/installed-base.apk"
"${ADB_DEVICE[@]}" pull "$APP_PATH" "$INSTALLED_APK" > /dev/null

python3 "$ROOT/scripts/read_apk_payload.py" "$DEBUG_APK" > "$OUT/apk-debug.txt"
python3 "$ROOT/scripts/read_apk_payload.py" "$RELEASE_APK" > "$OUT/apk-release.txt"
python3 "$ROOT/scripts/read_apk_payload.py" "$INSTALLED_APK" > "$OUT/apk-installed.txt"

for pair in "debug:$DEBUG_APK" "release:$RELEASE_APK" "installed:$INSTALLED_APK"; do
  name="${pair%%:*}"
  apk="${pair#*:}"
  if ! python3 "$ROOT/scripts/read_apk_payload.py" "$apk" --prefix assets/space-tools/ \
    > "$OUT/space-tools-$name.txt"; then
    echo "no assets/space-tools/ entry in $apk" > "$OUT/space-tools-$name.txt"
  fi
done

extract_rootfs() { # extract_rootfs <entry> <target>
  local entry="$1" target="$2"
  if unzip -p "$INSTALLED_APK" "$entry" > "$target" 2> /dev/null; then
    echo "shipped: $entry" > "$target.shipped.txt"
    return 0
  fi
  rm -f "$target"
  echo "absent from the installed APK: $entry" > "$target.absent.txt"
}

extract_rootfs "assets/spaces/base/rootfs-arm64-v8a.tzst" "$OUT/rootfs/base.tzst"
extract_rootfs "assets/spaces/gnu/gnu-arm64-v8a.tzst" "$OUT/rootfs/gnu.tzst"

for name in base gnu; do
  tarball="$OUT/rootfs/$name.tzst"
  if [ ! -f "$tarball" ]; then
    echo "absent from the installed APK" > "$OUT/rootfs-$name.txt"
    continue
  fi
  python3 "$ROOT/scripts/read_rootfs_payload.py" "$tarball" --depth 2 > "$OUT/rootfs-$name.txt"
done

if [ -f "$OUT/rootfs/base.tzst" ]; then
  python3 "$ROOT/scripts/read_rootfs_payload.py" "$OUT/rootfs/base.tzst" \
    --depth 3 --prefix usr/lib/python3.12/site-packages > "$OUT/rootfs-base-site-packages.txt"
  python3 "$ROOT/scripts/read_rootfs_payload.py" "$OUT/rootfs/base.tzst" \
    --depth 2 --prefix usr/lib/python3.12 > "$OUT/rootfs-base-python.txt"
fi

sha256sum "$OUT/rootfs/"*.tzst "$ROOT/app/src/main/assets/spaces/base/rootfs-arm64-v8a.tzst" \
  "$ROOT/app/src/main/assets/spaces/gnu/gnu-arm64-v8a.tzst" > "$OUT/rootfs-sha256.txt" 2> /dev/null || true

find "$ROOT/app/src/main/assets" -type f -printf '%s\t%p\n' | sort -nr > "$OUT/assets-tree.txt"
stat -c '%s\t%n' "$DEBUG_APK" "$RELEASE_APK" "$INSTALLED_APK" > "$OUT/apk-sizes.txt"
sha256sum "$DEBUG_APK" "$RELEASE_APK" "$INSTALLED_APK" > "$OUT/apk-sha256.txt"
grep -n "isMinifyEnabled" "$ROOT/app/build.gradle.kts" > "$OUT/minify.txt" || true

adb_shell dumpsys diskstats > "$OUT/diskstats.txt"
if ! python3 "$ROOT/scripts/read_app_storage.py" "$OUT/diskstats.txt" > "$OUT/app-storage.txt"; then
  echo "storage: n/a - this device's dumpsys diskstats reports totals without Package Names" > "$OUT/app-storage.txt"
fi

printf 'wrote %s\n' "$OUT"
