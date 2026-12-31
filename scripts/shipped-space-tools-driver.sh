#!/usr/bin/env bash
# What the APK still ships under `assets/space-tools` is what a Space runs: after the two tests and
# the ruff config moved out of `assets/` - the APK carries no test material
# (`app/src/test/java/com/jupydroid/app/data/space/ShippedSpaceToolsTest.kt`) - a real Space's
# terminal answers with the docker front's help page and the env helper's pip, and the installed
# base APK lists exactly the eleven runtime scripts.
#
#   ANDROID_SERIAL=<tablet> scripts/shipped-space-tools-driver.sh <label>
#
# Writes under the driver's own output directory:
#   flow/                    the flow's screenshots, `maestro.log` and `logcat.txt`
#   terminal.png, ui.xml     the same moment, as a person sees it and as the tree reports it
#   apk-space-tools.txt      the installed base APK's `assets/space-tools/` entries
#
# TABLET ONLY (SM-X216B). Only arm64 ships a rootfs; on x86_64 `MainActivity` falls back to a fake
# gateway that echoes what it is sent, so a shell there proves nothing about the server.
#
# A demo, not a gate: it runs a real Space's terminal, and the app was not running when it started,
# so the exit stops it and removes the two files the terminal wrote.
# NOT A SUITE FLOW: it needs a required positional argument that names its mode or evidence.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

LABEL="${1:-}"
[ -n "$LABEL" ] || { echo "usage: $0 <label>" >&2; exit 2; }

MODEL="$("$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B|SM-X216B) ;;
  *) echo "refused: this driver must run on the tablet (SM-X216B); this is '$MODEL'" >&2; exit 1 ;;
esac

OUT="${EVIDENCE_ROOT:-$ROOT/evidence/shipped-space-tools-$LABEL}"
mkdir -p "$OUT"
mapfile -t adb < <(device_adb)

cleanup() {
  "${adb[@]}" shell "run-as $APP rm -f \"$NOTEBOOK_DIR/docker-front.txt\" \"$NOTEBOOK_DIR/env-helper.txt\"" || true
  "${adb[@]}" shell am force-stop "$APP" || true
}
trap cleanup EXIT

run_flow "$ROOT/.maestro/space-tools-ship-and-run.yaml" "$OUT/flow"

# The tools' own answers, written inside the Space - the transcript itself is not readable by a11y.
wait_for_workspace_text docker-front.txt "Docker-CLI verbs over proot-distro" 60
wait_for_workspace_text env-helper.txt "pip " 120

"${adb[@]}" exec-out screencap -p > "$OUT/terminal.png"
"${adb[@]}" shell uiautomator dump /sdcard/shipped-tools-ui.xml >/dev/null
"${adb[@]}" exec-out cat /sdcard/shipped-tools-ui.xml > "$OUT/ui.xml"

# The artifact that shipped: the installed base APK's own central directory.
APK_PATH="$("${adb[@]}" shell pm path "$APP" | sed -n 's/^package://p' | head -n 1 | tr -d '\r')"
[ -n "$APK_PATH" ] || { echo "could not resolve $APP's base APK on the device" >&2; exit 1; }
"${adb[@]}" pull "$APK_PATH" "$OUT/installed-base.apk" >/dev/null
python3 "$ROOT/scripts/read_apk_payload.py" "$OUT/installed-base.apk" --prefix assets/space-tools/ \
  | tee "$OUT/apk-space-tools.txt"

grep -qx "entries: 11" "$OUT/apk-space-tools.txt" ||
  { echo "the installed APK does not carry the eleven runtime scripts" >&2; exit 1; }
if grep -qE "(_test\.py|\.toml)$" "$OUT/apk-space-tools.txt"; then
  echo "the installed APK carries test or config material under assets/space-tools" >&2
  exit 1
fi

echo "evidence: $OUT"
