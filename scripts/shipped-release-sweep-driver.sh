#!/usr/bin/env bash
# What ships runs: the *release* APK, signed with the same key as the debug install so the Spaces
# survive the update, driven through every surface a release owes on the tablet - a notebook's
# cell, the language server's popup, the Space's terminal and its two shipped tools, the Git panel,
# the AI panel, Settings -> Licences, the debugger, and a killed process relaunched with its
# notebook and its theme.
#
#   tools/rootfs/stage-app-artifacts.sh arm64-v8a       # once per rootfs build
#   devjob scripts/gradlew-jbr :app:assembleRelease     # the artifact under test
#   devjob scripts/gradlew-jbr :app:assembleDebug       # what the teardown puts back
#   ANDROID_SERIAL=<tablet> scripts/shipped-release-sweep-driver.sh <label>
#
# TABLET ONLY (SM-X216B). Only arm64 ships a rootfs; on x86_64 `MainActivity` falls back to a fake
# gateway that echoes what it is sent, so a shell there proves nothing about the server.
#
# NOT A SUITE FLOW: its subject is a release APK, which `scripts/run-all-flows.sh` never builds, and
# it installs that build over the debug one for the length of an eight-flow sweep.
#
# **A release APK is not debuggable, so `run-as` stops working the moment it is installed.** That is
# why the workspace is reset and the debugger's and the language server's fixtures seeded *before*
# the install, and why every
# assertion after it is on the device's own screen: the terminal's grid reports empty to a11y
# (`architecture/cross-cutting.md` §8.6), so its commands `tee` into the workspace and the file is
# opened in the editor, where the answer is visible.
#
# Writes under the driver's own evidence directory (local, never committed - ADR-0132):
#   install.txt              the signature and version before and after, whether the install
#                            under test is still debuggable, and the teardown's own reinstall
#   payload.txt, gate.txt    the installed base APK's groups, and check_shipped_apk.py's verdict
#   <flow>/                  each flow's screenshots, maestro.log, logcat and a UI dump
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"
# shellcheck source=scripts/debug-build-restore.sh
. "$ROOT/scripts/debug-build-restore.sh"

LABEL="${1:-}"
[ -n "$LABEL" ] || { echo "usage: $0 <label>" >&2; exit 2; }

OUT="${EVIDENCE_ROOT:-$ROOT/evidence/shipped-release-sweep-$LABEL}"
mkdir -p "$OUT"
mapfile -t adb < <(device_adb)

MODEL="$("${adb[@]}" shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B|SM-X216B) ;;
  *) echo "refused: this driver must run on the tablet (SM-X216B); this is '$MODEL'" >&2; exit 1 ;;
esac

UNSIGNED="$ROOT/app/build/outputs/apk/release/app-release-unsigned.apk"
DEBUG_APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
SIGNED="$OUT/app-release-debug-signed.apk"
KEYSTORE="$HOME/.android/debug.keystore"
BUILD_TOOLS="$(find "$HOME/Android/Sdk/build-tools" -mindepth 1 -maxdepth 1 -type d | sort -V | tail -n 1)"

[ -f "$UNSIGNED" ] ||
  { echo "no $UNSIGNED: build it with 'devjob scripts/gradlew-jbr :app:assembleRelease'" >&2; exit 1; }
[ -f "$DEBUG_APK" ] ||
  { echo "no $DEBUG_APK: build it with 'devjob scripts/gradlew-jbr :app:assembleDebug'" >&2; exit 1; }
[ -f "$KEYSTORE" ] ||
  { echo "no $KEYSTORE: the release is signed with the debug key so it installs over the debug build" >&2; exit 1; }

# What the device looked like before this driver touched it, put back by the teardown. Read, never
# remembered: the tablet is the user's own and its settings are whatever they last chose.
user_rotation="$("${adb[@]}" shell settings get system user_rotation | tr -d '\r')"
accelerometer_rotation="$("${adb[@]}" shell settings get system accelerometer_rotation | tr -d '\r')"
font_scale="$("${adb[@]}" shell settings get system font_scale | tr -d '\r')"

restore() {
  local status=$?
  "${adb[@]}" shell am force-stop "$APP" || true
  # A failed restore fails the sweep: the tablet is the verification device, and leaving a release
  # build on it makes every seeding driver after this one fail with "unknown package" and no reason.
  restore_debug_build "$DEBUG_APK" "$OUT/install.txt" || status=1
  "${adb[@]}" shell settings put system user_rotation "$user_rotation" >/dev/null || true
  "${adb[@]}" shell settings put system accelerometer_rotation "$accelerometer_rotation" >/dev/null || true
  "${adb[@]}" shell settings put system font_scale "$font_scale" >/dev/null || true
  exit "$status"
}
trap restore EXIT

require_installed_app || exit 1
require_unlocked_device || exit 1

# The debuggable build is what goes on first: `reset_notebooks` and `seed_notebook` are `run-as`, which
# only a debuggable install answers, and the debugger's fixture has to be in the Space *before* the
# update for the sweep to prove the update kept it. The fixture is `debugger-stop.ipynb`'s, whose flow
# carries the measured gutter point (`debugger-stops-at-breakpoint.yaml`, 45%); the sibling flows that
# tap 39% were measured before the number column moved and arm nothing.
reset_notebooks
seed_notebook "$ROOT/.maestro/fixtures/debugger-stop.ipynb" "Debugger Stop"
# The language server's own notebook, seeded here for the same reason: `run-as` is what puts a
# fixture on the device, and only the debuggable build answers it. The sweep's language-server flow
# opens it after the update, so the popup it asserts on comes from the shipped rootfs's `pylsp`.
seed_notebook "$ROOT/.maestro/fixtures/language-completion.ipynb" "Language Completion"

signature_of() {
  # The package's own certificate, as `dumpsys` prints it inside `PackageSignatures{}`. Anchored on
  # the hex digest so the line's later `past signatures:[]` cannot match first and report nothing.
  "${adb[@]}" shell dumpsys package "$APP" | tr -d '\r' |
    grep -oE 'signatures:\[[0-9a-f]+\]' | sed -n '1p'
}

version_of() {
  "${adb[@]}" shell dumpsys package "$APP" | tr -d '\r' | sed -n 's/.*versionName=\([^ ]*\).*/\1/p' | sed -n '1p'
}

debuggable_count() {
  "${adb[@]}" shell dumpsys package "$APP" | grep -c 'DEBUGGABLE' || true
}

before_signature="$(signature_of)"
before_version="$(version_of)"

# ---- the artifact: signed with the debug key so it installs over the debug build ----
# apksigner's wrapper execs a bare `java` from PATH and never reads JAVA_HOME, so its bin/ is put
# on PATH for that one call, as scripts/release-install-demo-driver.sh does.
{
  echo "\$ apksigner sign --ks ~/.android/debug.keystore app-release-unsigned.apk"
  PATH="${JAVA_HOME:+$JAVA_HOME/bin:}$PATH" "$BUILD_TOOLS/apksigner" sign --ks "$KEYSTORE" \
    --ks-pass pass:android --key-pass pass:android --ks-key-alias androiddebugkey --out "$SIGNED" "$UNSIGNED"
  PATH="${JAVA_HOME:+$JAVA_HOME/bin:}$PATH" "$BUILD_TOOLS/apksigner" verify --print-certs "$SIGNED" | sed -n '1,4p'
  echo
  echo "debug install before the update: versionName=$before_version signature=$before_signature"
  "${adb[@]}" install --no-incremental -r "$SIGNED"
} >"$OUT/install.txt" 2>&1

after_signature="$(signature_of)"
after_version="$(version_of)"
debuggable="$(debuggable_count)"
{
  echo "release install after the update: versionName=$after_version signature=$after_signature"
  echo "debuggable flags on the installed package: $debuggable (0 is what a release build reports)"
} >>"$OUT/install.txt"
[ -n "$before_signature" ] && [ "$before_signature" = "$after_signature" ] ||
  { echo "the update changed the signing key: '$before_signature' -> '$after_signature'" >&2; exit 1; }
[ "$debuggable" -eq 0 ] ||
  { echo "the install under test is still debuggable; the release APK did not replace the debug one" >&2; exit 1; }

# ---- the artifact the device runs, read off the device ----
APK_PATH="$("${adb[@]}" shell pm path "$APP" | sed -n 's/^package://p' | sed -n '1p' | tr -d '\r')"
[ -n "$APK_PATH" ] || { echo "could not resolve $APP's base APK on the device" >&2; exit 1; }
"${adb[@]}" exec-out cat "$APK_PATH" >"$OUT/installed-base.apk"
python3 "$ROOT/scripts/read_apk_payload.py" "$OUT/installed-base.apk" --top 6 >"$OUT/payload.txt"
python3 "$ROOT/scripts/check_shipped_apk.py" "$OUT/installed-base.apk" >"$OUT/gate.txt" 2>&1 ||
  { cat "$OUT/gate.txt" >&2; exit 1; }

# The payload itself, read out of the APK the device installed: the gate over the four classes and the
# size reading, on the blob a person downloads rather than on the one the build staged.
for asset in "base/rootfs-arm64-v8a.tzst" "gnu/gnu-arm64-v8a.tzst"; do
  unzip -p "$OUT/installed-base.apk" "assets/spaces/$asset" >"$OUT/$(basename "$asset")"
done
python3 "$ROOT/scripts/check_rootfs_payload.py" \
  "$OUT/rootfs-arm64-v8a.tzst" "$OUT/gnu-arm64-v8a.tzst" >"$OUT/gate-rootfs.txt" 2>&1 ||
  { cat "$OUT/gate-rootfs.txt" >&2; exit 1; }
{
  python3 "$ROOT/scripts/read_rootfs_payload.py" "$OUT/rootfs-arm64-v8a.tzst" --top 4
  python3 "$ROOT/scripts/read_rootfs_payload.py" "$OUT/gnu-arm64-v8a.tzst" --top 4
} >"$OUT/payload-rootfs.txt"

# A UI dump of the screen each flow leaves, beside the flow's own screenshots: a dump says what the
# tree holds, a screenshot says what a person sees, and the item's demo owes both.
dump_ui() {
  "${adb[@]}" shell uiautomator dump /sdcard/sweep-ui.xml >/dev/null || { echo "no UI dump at $1" >&2; return 0; }
  "${adb[@]}" exec-out cat /sdcard/sweep-ui.xml >"$1"
  "${adb[@]}" shell rm -f /sdcard/sweep-ui.xml
}

run_sweep_flow() {
  local flow="$1" name="$2"
  run_flow "$ROOT/.maestro/$flow" "$OUT/$name" || exit 1
  dump_ui "$OUT/$name/ui.xml"
}

# The popup alone is half the claim: the kernel answers some completions too. `os.path.jo` is not
# one of them - nothing ran `import os` in the kernel's namespace - so the answer is the language
# server's, and `lsp.start` is the adapter's own record that it spawned the process at all
# (`scripts/language-completion-driver.sh`'s two halves, on the release build's payload).
require_language_server_answered() {
  local dir="$1"
  grep -q '"stage":"lsp.start"' "$dir/logcat.txt" ||
    { echo "no lsp.start in $dir/logcat.txt: the release build never spawned the language server" >&2; return 1; }
  grep -q 'Completion join' "$dir/maestro.log" ||
    { echo "no 'Completion join' in $dir/maestro.log: the language server's answer never reached the popup" >&2; return 1; }
}

# The PRD's own order: a cell, the language server, the shell and the Git panel, the AI panel and a
# setting, Settings -> Licences, the debugger on the fixture the update kept, then a killed process
# relaunched.
run_sweep_flow release-install-demo.yaml notebook
# Cleared so `require_language_server_answered` reads only what this flow did: an `lsp.start` the
# notebook flow left behind is in the same buffer and would satisfy it without a spawn here.
"${adb[@]}" logcat -c
run_sweep_flow language-completion.yaml language-server
require_language_server_answered "$OUT/language-server" || exit 1
run_sweep_flow release-sweep-terminal-and-git.yaml terminal-and-git
run_sweep_flow release-sweep-compiling-install.yaml compiling-install
run_sweep_flow release-sweep-chat-and-theme.yaml chat-and-theme
run_sweep_flow release-sweep-licences.yaml licences
run_sweep_flow debugger-stops-at-breakpoint.yaml debugger

"${adb[@]}" shell am force-stop "$APP"
run_sweep_flow release-sweep-relaunch.yaml relaunch

echo "swept $LABEL: $(sed -n 's/^dex: /dex /p;s/^res: / res /p' "$OUT/gate.txt" | tr -d '\n')"
echo "evidence in $OUT"
