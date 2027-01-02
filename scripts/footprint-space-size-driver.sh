#!/usr/bin/env bash
# J4's remaining half: the Space's own directories, read on the tablet through a `du`-printing
# notebook cell. The installed release is not debuggable and the terminal's rows are drawn rather
# than composed, so the reading is the notebook's composed output: `du -sk` over every top-level
# directory of the running Space, extracted from a UI dump and put beside the app's `dumpsys
# diskstats` split. The directories the app provisions are named by SpaceDirs.kt
# (app/src/main/java/com/jupydroid/app/data/space/SpaceDirs.kt); everything else is the image.
#
#   ANDROID_SERIAL=<serial> scripts/footprint-space-size-driver.sh <label>
#
# A cell run is arm64-only: on the x86_64 emulator the app falls back to FakeKernelGateway and
# echoes the cell's source, so the driver refuses a device that is not the tablet (ADR-0003).
#
# A measurement, not a gate (ADR-0067). The output stays under the local evidence root and is never
# committed (ADR-0132).
# NOT A SUITE FLOW: it needs a required positional argument that names its mode or evidence.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/device-reads.sh
. "$ROOT/scripts/device-reads.sh"
# shellcheck source=scripts/reporting-helpers.sh
. "$ROOT/scripts/reporting-helpers.sh"
# shellcheck source=scripts/device-evidence.sh
. "$ROOT/scripts/device-evidence.sh"
ADB="${ADB:-$(command -v adb 2>/dev/null || true)}"
[ -n "$ADB" ] || ADB="$HOME/Android/Sdk/platform-tools/adb"
APP="com.jupydroid.app"
ACTIVITY="$APP/.MainActivity"
FIXTURE="$ROOT/.maestro/fixtures/space-dirs.ipynb"
ROW="Space Directories.ipynb"
SOURCE_LABEL="# space-dirs: every top-level directory"
LABEL="${1:-}"
SETTLE_SECONDS="${SETTLE_SECONDS:-2}"
OPEN_TIMEOUT_SECONDS="${OPEN_TIMEOUT_SECONDS:-180}"
RUN_TIMEOUT_SECONDS="${RUN_TIMEOUT_SECONDS:-300}"

[ -n "$LABEL" ] || { echo "usage: $0 <label>" >&2; exit 2; }
[ -f "$FIXTURE" ] || { echo "no fixture at $FIXTURE; expected scripts/make_space_dirs_notebook.py to have written it" >&2; exit 1; }

ADB_DEVICE=("$ADB")
[ -z "${ANDROID_SERIAL:-}" ] || ADB_DEVICE+=(-s "$ANDROID_SERIAL")

SERIAL="$("${ADB_DEVICE[@]}" get-serialno | tr -d '\r')"
MODEL="$(adb_shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B|SM-X216B) ;;
  *) fail "refused: $MODEL has no arm64 Space rootfs; a cell run there echoes its source (ADR-0003)" ;;
esac

OUT="${EVIDENCE_ROOT:-$ROOT/evidence/footprint}/space-size-$SERIAL-$LABEL"
WORK="$OUT/.work"
mkdir -p "$OUT" "$WORK"

{
  echo "serial=$SERIAL"
  adb_shell getprop ro.product.model
  adb_shell getprop ro.product.cpu.abi
  adb_shell getprop ro.build.version.sdk
  adb_shell getprop ro.build.type
  echo "commit=$(git -C "$ROOT" rev-parse HEAD)"
} | tr -d '\r' >"$OUT/device.txt"
adb_shell wm size | tr -d '\r' >"$OUT/wm-size.txt"
adb_shell wm density | tr -d '\r' >"$OUT/wm-density.txt"
read -r SCREEN_W SCREEN_H < <(
  adb_shell dumpsys display | sed -n 's/.*logicalFrame=Rect(0, 0 - \([0-9]*\), \([0-9]*\)).*/\1 \2/p' | head -1
)
[[ "$SCREEN_W" =~ ^[1-9][0-9]*$ && "$SCREEN_H" =~ ^[1-9][0-9]*$ ]] ||
  fail "no logical frame from dumpsys display; got '${SCREEN_W:-}'x'${SCREEN_H:-}'"
SWIPE_X=$((SCREEN_W / 2))
SWIPE_TOP=$((SCREEN_H / 4))
SWIPE_BOTTOM=$((SCREEN_H * 3 / 4))
printf 'screen=%sx%s\n' "$SCREEN_W" "$SCREEN_H" >>"$OUT/device.txt"

# --- the shared node readers, Spaces navigation and fixture import ----------------------------

# shellcheck source=scripts/footprint-ui.sh
. "$ROOT/scripts/footprint-ui.sh"
# shellcheck source=scripts/footprint-space.sh
. "$ROOT/scripts/footprint-space.sh"
# shellcheck source=scripts/footprint-notebook.sh
. "$ROOT/scripts/footprint-notebook.sh"

# --- navigation and capture ------------------------------------------------------------------

hide_keyboard() { adb_shell input keyevent 111 >/dev/null 2>&1 || true; sleep 0.3; }

focus_source() { # focus_source - the cell's EditText takes the input
  local center
  for _ in 1 2 3 4; do
    center="$(center_of "$SOURCE_LABEL" --on-screen)" || return 1
    tap_center "$center"
    sleep 0.7
    if center_of "$SOURCE_LABEL" --focused >/dev/null; then
      return 0
    fi
  done
  return 1
}

run_cell() { # run_cell - Ctrl+Enter, then the cell's own end marker
  focus_source || fail "the $ROW cell never took input"
  adb_shell input keycombination 113 66 >/dev/null
  # The keyboard covers the cell and its output; the run continues without it.
  hide_keyboard
  if ! wait_center "SPACE-DIRS-END" "$RUN_TIMEOUT_SECONDS" --text-view >/dev/null; then
    capture_state "$OUT/failed-run"
    fail "the cell never printed SPACE-DIRS-END in ${RUN_TIMEOUT_SECONDS}s"
  fi
  sleep "$SETTLE_SECONDS"
}

reveal_output() {
  for _ in 1 2 3 4; do
    if center_of "SPACE-DIRS" --text-view --on-screen >/dev/null; then
      return 0
    fi
    adb_shell input swipe "$SWIPE_X" "$SWIPE_BOTTOM" "$SWIPE_X" "$SWIPE_TOP" 250 >/dev/null
    sleep 0.3
  done
  return 1
}

# --- one reading -----------------------------------------------------------------------------

echo "importing the fixture and starting base" >&2
refresh_fixture "$FIXTURE" "$ROW"
"${ADB_DEVICE[@]}" logcat -c >/dev/null 2>&1 || true

launch_app
wait_center "Spaces" 60 >/dev/null || fail "the app never showed its shell after launch"
capture_state "$OUT/01-spaces-home"

echo "opening $ROW" >&2
open_notebook "$ROW"
capture_state "$OUT/02-notebook"
adb_shell dumpsys diskstats >"$OUT/diskstats-before.txt"

echo "running the cell" >&2
run_cell
reveal_output || fail "the SPACE-DIRS output never came on screen"
capture_state "$OUT/03-output"
"${ADB_DEVICE[@]}" logcat -d >"$OUT/logcat.txt" 2>/dev/null || true
adb_shell dumpsys diskstats >"$OUT/diskstats.txt"

python3 "$ROOT/scripts/ui_node_text.py" "$OUT/03-output.xml" "SPACE-DIRS" --text-view >"$OUT/space-dirs.txt"
python3 "$ROOT/scripts/read_space_dirs.py" "$OUT/space-dirs.txt" --diskstats "$OUT/diskstats.txt" |
  tee "$OUT/summary.txt"
echo "evidence: $OUT"
