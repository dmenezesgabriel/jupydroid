#!/usr/bin/env bash
# A closed terminal tab ends its shell, a covered tab's shell keeps answering, and the Running
# panel holds no Terminal row after the last tab goes - including after a relaunch, because the
# end happened on the server.
#
#   ANDROID_SERIAL=<tablet> scripts/closed-tab-ends-shell-driver.sh <label> [cycles]
#
# Each cycle force-stops the app first (which ends the Space's server and every shell it held, so
# the cycle starts from "no shell" rather than the last cycle's leftovers), runs
# `.maestro/closed-tab-ends-its-shell.yaml`, then reads:
#
#   cycle-<n>/flow/            the flow's screenshots, maestro.log and logcat.txt
#   cycle-<n>/panel.png        the panel after the flow's relaunch, as a person sees it
#   cycle-<n>/ui.xml           the same moment's tree, read for `Shut Down: terminals/` rows
#   cycle-<n>/terminals.txt    those rows - empty is the claim
#   cycle-<n>/meminfo.txt      the app's own reading after the cycle
#
# The shell's answers are `tee`'d into the workspace by the flow and grepped here, not asserted on
# the transcript: `architecture/cross-cutting.md` §8.6 records that the terminal grid's per-row text
# reports empty to a11y on this device.
#
# TABLET ONLY (SM-X216B). Only arm64 ships a rootfs; on x86_64 `MainActivity` falls back to a fake
# gateway that echoes what it is sent, so a "shell" there proves nothing about the server.
#
# A measurement and a demo, not a suite flow: each cycle spends its time in a real Space's terminal.
# NOT A SUITE FLOW: it needs a required positional argument that names its mode or evidence.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

LABEL="${1:-}"
CYCLES="${2:-3}"
[ -n "$LABEL" ] || { echo "usage: $0 <label> [cycles]" >&2; exit 2; }
[[ "$CYCLES" =~ ^[1-9][0-9]*$ ]] || { echo "cycles must be a positive integer, got '$CYCLES'" >&2; exit 2; }

MODEL="$("$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B|SM-X216B) ;;
  *) echo "refused: this driver must run on the tablet (SM-X216B); this is '$MODEL'" >&2; exit 1 ;;
esac

OUT="${EVIDENCE_ROOT:-$ROOT/evidence/closed-tab-ends-shell-$LABEL}"
mkdir -p "$OUT"
mapfile -t adb < <(device_adb)

for cycle in $(seq 1 "$CYCLES"); do
  dir="$OUT/cycle-$cycle"
  mkdir -p "$dir"
  echo "cycle $cycle: force-stop, then the flow" >&2
  reset_notebooks

  run_flow "$ROOT/.maestro/closed-tab-ends-its-shell.yaml" "$dir/flow"

  # The two shells' own answers, computed inside the Space and left in its workspace.
  wait_for_workspace_text closed-tab-answer.txt "42" 30
  wait_for_workspace_text covered-tab-answer.txt "still-here" 30

  "${adb[@]}" shell dumpsys meminfo "$APP" > "$dir/meminfo.txt"
  "${adb[@]}" exec-out screencap -p > "$dir/panel.png"
  "${adb[@]}" shell uiautomator dump /sdcard/closed-tab-ui.xml >/dev/null
  "${adb[@]}" exec-out cat /sdcard/closed-tab-ui.xml > "$dir/ui.xml"
  python3 "$ROOT/scripts/read_ui_labels.py" "$dir/ui.xml" "Shut Down: terminals/" > "$dir/terminals.txt"

  if [ -s "$dir/terminals.txt" ]; then
    echo "the panel still lists a shell after every terminal tab closed:" >&2
    cat "$dir/terminals.txt" >&2
    exit 1
  fi
  echo "cycle $cycle: no Terminal row in the panel" >&2
done

python3 "$ROOT/scripts/read_app_memory.py" "$OUT"/cycle-*/meminfo.txt | tee "$OUT/summary.txt"
echo "evidence: $OUT"
