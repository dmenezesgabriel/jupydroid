#!/usr/bin/env bash
# **A notebook another tool wrote opens, whatever its metadata holds.**
#
# `Notebook.metadataString` read `metadata.language_info.name` with `jsonPrimitive`, which throws
# on an object - the editor drew that throw as the notebook's whole error, so the file never
# opened - and reads a JSON null as the literal `"null"`, which the picker draws as
# *Start null Kernel* (`app/src/main/java/com/jupydroid/app/domain/model/Notebook.kt`,
# `app/src/main/java/com/jupydroid/app/domain/model/KernelPicker.kt`). The flow opens one notebook
# whose name is an object and runs its cell, then one whose name is null and reads the picker.
#
#   scripts/malformed-metadata-opens-driver.sh
#
# TABLET ONLY (SM-X216B): the first notebook runs a cell, and only arm64 ships a rootfs - on x86_64
# the app falls back to `FakeKernelGateway`, which echoes the source back.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

mapfile -t DEVICE_ADB < <(device_adb)

MODEL="$("${DEVICE_ADB[@]}" shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B|SM-X216B) ;;
  *) echo "refused: this driver must run on the tablet (SM-X216B); this is '$MODEL'"; exit 1 ;;
esac

EVIDENCE="${EVIDENCE_ROOT:-$ROOT/evidence/jd143-malformed-metadata/demo}"
mkdir -p "$EVIDENCE"

# Emptying the workspace is the suite's isolation rule (scripts/check_driver_isolation.py): the two
# seeded notebooks have to be the ones the flow opens, and a leftover copy would already carry the
# `42` the flow asserts on.
reset_notebooks
seed_notebook "$ROOT/.maestro/fixtures/malformed-metadata.ipynb" "Malformed Metadata"
seed_notebook "$ROOT/.maestro/fixtures/null-language.ipynb" "Null Language"

# Writes the accessibility tree of what is on screen to [destination].
dump_to() {
  "${DEVICE_ADB[@]}" shell uiautomator dump /sdcard/malformed-metadata.xml >/dev/null
  "${DEVICE_ADB[@]}" exec-out cat /sdcard/malformed-metadata.xml >"$1"
  "${DEVICE_ADB[@]}" shell rm -f /sdcard/malformed-metadata.xml
}

# The same tree, kept as evidence under the screen's own name.
dump_screen() {
  dump_to "$EVIDENCE/$1.xml"
}

# Taps the centre of the node [label] names, the way a person taps what they read on screen.
# Fails when the label is not on screen, so the caller can bring it there.
tap_named() {
  local label="$1" point
  dump_to "$EVIDENCE/screen.xml"
  point="$(python3 "$ROOT/scripts/ui_node_center.py" "$EVIDENCE/screen.xml" "$label" --enabled --on-screen)"
  # shellcheck disable=SC2086  # two numbers, deliberately split.
  "${DEVICE_ADB[@]}" shell input tap $point
}

# Opens the row [label] names, scrolling up for it when it is above the fold - the seed wrote this
# notebook first, so it sits above the one the flow left the list on. The same
# `scrollUntilVisible` the flow uses, and only for the dumps taken after it.
open_row() {
  local label="$1" attempt=0
  while [ "$attempt" -lt 4 ]; do
    if tap_named "$label"; then return 0; fi
    "${DEVICE_ADB[@]}" shell input swipe 550 400 550 900 300
    attempt=$((attempt + 1))
  done
  echo "the '$label' row was not reachable for its dump" >&2
  return 1
}

flow_status=0
run_flow "$ROOT/.maestro/malformed-metadata-opens.yaml" "$EVIDENCE" || flow_status=$?

# The screens the flow changed, dumped through `adb` rather than only asserted by Maestro, so the
# evidence holds what a screen reader would: the flow is left on the notebook whose language is
# null, and the screens beside it are one Cancel, one back and one row away.
dump_screen 06-null-language-notebook
if [ "$flow_status" -eq 0 ]; then
  if tap_named "No Kernel"; then
    dump_screen 07-null-language-picker
    # The dialog's own dismiss label is the kernel's display name while nothing is bound, so the
    # system back closes it in every state.
    "${DEVICE_ADB[@]}" shell input keyevent KEYCODE_BACK
  fi
  "${DEVICE_ADB[@]}" shell input keyevent KEYCODE_BACK
  dump_screen 08-files
  open_row "Malformed Metadata.ipynb" && dump_screen 09-malformed-notebook
fi

"${DEVICE_ADB[@]}" shell logcat -d -s JupydroidSpace AndroidRuntime >"$EVIDENCE/logcat-app.txt" 2>/dev/null || true
if grep -qE "FATAL EXCEPTION.*com\.jupydroid\.app|Process: com\.jupydroid\.app" "$EVIDENCE/logcat-app.txt"; then
  echo "the app's process died during the flow" >&2
  exit 1
fi

exit "$flow_status"
