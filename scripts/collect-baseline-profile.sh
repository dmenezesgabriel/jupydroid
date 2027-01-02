#!/usr/bin/env bash
# Writes the app's half of the release's baseline profile: installs the `profileable` build on the
# tablet, clears what ART recorded, drives the journeys the release is judged on, and saves what the
# runtime collected into `app/src/main/baseline-prof.txt` - the file `:app:assembleRelease` compiles
# into `assets/dexopt/baseline.prof`.
#
#   scripts/collect-baseline-profile.sh [label]
#
# The journey is `scripts/footprint-notebook-driver.sh`, not a second copy of it: the cold launch,
# the 30-cell notebook, its scroll, both edits and a run are exactly what a capture must cover, and
# they are exactly what the item is judged on. The profile therefore describes the frames the
# measurements read. What ART dumps is a superset of the baseline-profile format, so
# `scripts/normalize_art_profile.py` reduces it to the rules profgen compiles: a line carrying the
# inline-cache annotation or an array class compiles to nothing, silently.
#
# The capture build is `:app:assembleProfileable`: the release configuration with R8 off, neither
# optimized nor debuggable, and `android:profileable` so `pm dump-profiles` reads it without root.
# That is the build the platform's manual capture procedure requires
# (https://developer.android.com/topic/performance/baselineprofiles/manually-create-measure); a
# capture from an R8-optimized build would record names a later release could not match, and one
# from a debuggable build would record the debug paths StrictMode arms.
#
# The tablet keeps the footprint notebook the journey imported, as every footprint run does:
# `refresh_fixture` replaces it on the next capture or measurement. Nothing else on the device is
# left changed - the profile-installer skip marker is deleted on the way out, so a later install is
# not silently denied its profile.
#
# TABLET ONLY (SM-X216B): a cell runs, and only arm64 ships a rootfs; the profile is also the
# release's, so a capture anywhere else would profile a build this product never runs (ADR-0003).
#
# Evidence - the journey's own screenshots, dumps and logcat, the dumped profile and the gate's
# counts - stays under the evidence root and is never committed (ADR-0132). What is committed is
# the profile the release compiles.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/device-reads.sh
. "$ROOT/scripts/device-reads.sh"
# shellcheck source=scripts/reporting-helpers.sh
. "$ROOT/scripts/reporting-helpers.sh"
ADB="${ADB:-$(command -v adb 2>/dev/null || true)}"
[ -n "$ADB" ] || ADB="$HOME/Android/Sdk/platform-tools/adb"
APP="com.jupydroid.app"
APK="$ROOT/app/build/outputs/apk/profileable/app-profileable.apk"
PROFILE_SOURCE="$ROOT/app/src/main/baseline-prof.txt"
PROFILE_REMOTE="/data/misc/profman/$APP-primary.prof.txt"
SKIP_ACTION="androidx.profileinstaller.action.SKIP_FILE"
SKIP_RECEIVER="$APP/androidx.profileinstaller.ProfileInstallReceiver"
LABEL="${1:-capture}"
DRAIN_SECONDS="${DRAIN_SECONDS:-5}"

[[ "$LABEL" =~ ^[A-Za-z0-9._-]+$ ]] || { echo "label must be [A-Za-z0-9._-]+, got '$LABEL'" >&2; exit 2; }
[ -f "$APK" ] || { echo "no $APK; expected ':app:assembleProfileable' to have built it" >&2; exit 1; }

ADB_DEVICE=("$ADB")
[ -z "${ANDROID_SERIAL:-}" ] || ADB_DEVICE+=(-s "$ANDROID_SERIAL")

SERIAL="$("${ADB_DEVICE[@]}" get-serialno | tr -d '\r')"
OUT="${EVIDENCE_ROOT:-$ROOT/evidence}/jd-145/$LABEL"
mkdir -p "$OUT"

# The release key is not needed for a build that never ships, and the debug key lets this install
# replace a developer build on the tablet without an uninstall - which would take the Spaces with
# it. The capture build's own manifest is the first proof it is the build the procedure names.
require_profileable_apk() {
  local build_tools manifest="$OUT/AndroidManifest.xml"
  build_tools="$(find "$HOME/Android/Sdk/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -n 1)"
  "$build_tools/aapt2" dump xmltree "$APK" --file AndroidManifest.xml >"$manifest"
  grep -qi "profileable" "$manifest" ||
    fail "the APK does not declare <profileable>; expected :app:assembleProfileable's isProfileable=true"
}

require_tablet() {
  local model
  model="$(adb_shell getprop ro.product.model | tr -d '\r')"
  case "$model" in
    SM_X216B | SM-X216B) ;;
    *) fail "refused: the capture profiles the release the tablet runs (SM-X216B); this device is '$model'" ;;
  esac
}

install_capture_build() {
  {
    echo "\$ adb install --no-incremental -r $(basename "$APK")"
    "${ADB_DEVICE[@]}" install --no-incremental -r "$APK"
  } 2>&1 | tr -d '\r' | tee "$OUT/install.txt"
  adb_shell dumpsys package "$APP" | tr -d '\r' >"$OUT/dumpsys-package.txt"
  local flags
  flags="$(sed -n 's/^ *flags=\[\(.*\)\]/\1/p' "$OUT/dumpsys-package.txt" | head -1)"
  case " $flags " in
    *" DEBUGGABLE "*)
      fail "the installed build has flags [$flags]; expected a non-debuggable capture build, whose profile the release can use"
      ;;
  esac
  echo "installed flags: [$flags]" >"$OUT/installed.txt"
}

# Profile Installer ships inside the app (Compose pulls it): left alone it would install the
# profile already in the APK on first launch and dirty the capture with a previous run's rules.
skip_profile_install() {
  adb_shell dumpsys package "$APP" | grep -q "profileinstaller.action.SKIP_FILE" || return 0
  adb_shell am broadcast -a "$SKIP_ACTION" --es EXTRA_SKIP_FILE_OPERATION WRITE_SKIP_FILE "$SKIP_RECEIVER" \
    >"$OUT/skip-profile-install.txt" 2>&1 || true
}

restore_profile_install() {
  adb_shell dumpsys package "$APP" | grep -q "profileinstaller.action.SKIP_FILE" || return 0
  adb_shell am broadcast -a "$SKIP_ACTION" --es EXTRA_SKIP_FILE_OPERATION DELETE_SKIP_FILE "$SKIP_RECEIVER" \
    >/dev/null 2>&1 || true
}
trap restore_profile_install EXIT

# Reference and current profiles both go, and the package is compiled back to `verify`, so what the
# dump reads afterwards is the journey's own record and nothing installed earlier.
clear_profiles() {
  adb_shell pm art clear-app-profiles "$APP" | tr -d '\r' | tee "$OUT/clear-profiles.txt"
  adb_shell cmd package compile -f -m verify "$APP" | tr -d '\r' | tee "$OUT/compile-verify.txt"
}

run_journey() {
  EVIDENCE_ROOT="$OUT/journey" nice -n 10 timeout 3600 \
    "$ROOT/scripts/footprint-notebook-driver.sh" "$LABEL" 1 >"$OUT/journey.log" 2>&1 ||
    fail "the journey failed; its evidence is under $OUT/journey"
}

# ART writes the profile out on demand for this command; a force-stop before it could lose the
# last of the journey, so it runs with the process still alive. The dump is a superset of the
# baseline-profile format - inline-cache annotations and array classes among its lines - and
# `scripts/normalize_art_profile.py` keeps the rules, without which profgen compiles those lines to
# nothing.
dump_profile() {
  local raw="$OUT/dump-prof.txt"
  sleep "$DRAIN_SECONDS"
  adb_shell pm dump-profiles --dump-classes-and-methods "$APP" | tr -d '\r' >"$OUT/dump-profiles.txt"
  "${ADB_DEVICE[@]}" exec-out cat "$PROFILE_REMOTE" >"$raw"
  [ -s "$raw" ] ||
    fail "no profile at $PROFILE_REMOTE after the journey; expected pm dump-profiles to write $PROFILE_SOURCE"
  python3 "$ROOT/scripts/normalize_art_profile.py" "$raw" >"$PROFILE_SOURCE"
}

{
  echo "serial=$SERIAL"
  adb_shell getprop ro.product.model
  adb_shell getprop ro.build.version.sdk
  adb_shell getprop ro.build.version.incremental
} | tr -d '\r' >"$OUT/device.txt"

require_tablet
require_profileable_apk
install_capture_build
skip_profile_install
clear_profiles
run_journey
dump_profile

python3 "$ROOT/scripts/check_baseline_profile.py" "$PROFILE_SOURCE" | tee "$OUT/profile-gate.txt"
echo "profile written to $PROFILE_SOURCE"
