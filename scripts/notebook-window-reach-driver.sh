#!/usr/bin/env bash
# Whether a screen reader still reaches a windowed notebook, and how the two layouts take it:
# the "270 lines hidden" row and an image output's own "Cell image output" name, the list's scroll
# action, every control's 48dp area, and the same notebook in landscape, portrait and dark.
#
#   ANDROID_SERIAL=<serial> scripts/notebook-window-reach-driver.sh [label]
#
# **What this measures, and what it does not.** The notebook windows by cell, so a cell off screen
# has no node at all (`EditorCellsWindowTest`); a screen reader reaches those cells by scrolling the
# list, which the `scrollUntilVisible` steps below do and the dumps show. It does not claim a cell
# off screen is composed - that half is the instrumented test's.
#
# Every state is a `uiautomator dump` plus a screenshot, read by `scripts/read_touch_targets.py` and
# by the name greps at the end. A measurement, not a gate: it prints and exits 0.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/device-reads.sh
. "$ROOT/scripts/device-reads.sh"
# shellcheck source=scripts/reporting-helpers.sh
. "$ROOT/scripts/reporting-helpers.sh"
# shellcheck source=scripts/device-evidence.sh
. "$ROOT/scripts/device-evidence.sh"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"
# shellcheck source=scripts/footprint-ui.sh
. "$ROOT/scripts/footprint-ui.sh"
# shellcheck source=scripts/footprint-space.sh
. "$ROOT/scripts/footprint-space.sh"
# shellcheck source=scripts/footprint-notebook.sh
. "$ROOT/scripts/footprint-notebook.sh"

APP="com.jupydroid.app"
ACTIVITY="$APP/.MainActivity"
FIXTURE="$ROOT/.maestro/fixtures/footprint-notebook.ipynb"
ROW="Footprint Notebook.ipynb"
OPEN_TIMEOUT_SECONDS="${OPEN_TIMEOUT_SECONDS:-300}"
LABEL="${1:-$(date +%Y%m%dT%H%M%S)}"
OUT="${EVIDENCE_ROOT:-$ROOT/evidence/notebook-window-reach}-$LABEL"
WORK="$OUT/.work"
mkdir -p "$OUT" "$WORK"

ADB_DEVICE=("$ADB")
[ -z "${ANDROID_SERIAL:-}" ] || ADB_DEVICE+=(-s "$ANDROID_SERIAL")

DENSITY="$(adb_shell wm density | tr -d '\r' | sed -n 's/.*Physical density: \([0-9]*\).*/\1/p' | head -1)"
[ -n "$DENSITY" ] || { echo "no density from wm density" >&2; exit 1; }

PRIOR_AUTO_ROTATION="$(adb_shell settings get system accelerometer_rotation | tr -d '\r')"
PRIOR_ROTATION="$(adb_shell settings get system user_rotation | tr -d '\r')"
PRIOR_NIGHT="$(adb_shell cmd uimode night | tr -d '\r' | sed 's/^Night mode: //')"

# shellcheck disable=SC2329 # called from the EXIT trap
restore_device() {
  [ -z "$PRIOR_AUTO_ROTATION" ] || adb_shell settings put system accelerometer_rotation "$PRIOR_AUTO_ROTATION" >/dev/null 2>&1 || true
  [ -z "$PRIOR_ROTATION" ] || adb_shell settings put system user_rotation "$PRIOR_ROTATION" >/dev/null 2>&1 || true
  [ -z "$PRIOR_NIGHT" ] || adb_shell cmd uimode night "$PRIOR_NIGHT" >/dev/null 2>&1 || true
}
trap restore_device EXIT

capture_reach_state() { # capture_reach_state <state-dir>
  local dir="$1"
  mkdir -p "$dir"
  dump_hierarchy "$dir/ui.xml" || { echo "no dump at $dir" >&2; return 1; }
  capture_screenshot "$dir/screen.png"
  python3 "$ROOT/scripts/read_touch_targets.py" "$dir/ui.xml" "$DENSITY" > "$dir/targets.txt"
  {
    echo "state=$dir density=$DENSITY"
    grep -o 'content-desc="[^"]*"' "$dir/ui.xml" | sort -u
  } > "$dir/names.txt"
}

import_fixture_or_replace() {
  # The VIEW door suffixes a taken name ("Footprint Notebook1.ipynb"), so the fixture's previous
  # copies go first - `notebook-draws-driver.sh`'s own clean, kept here so the row the flow taps is
  # the one this run imported.
  adb_shell am force-stop "$APP"
  adb_shell "run-as $APP sh -c 'cd files/spaces/base/home/jupydroid 2>/dev/null && rm -f \"Footprint Notebook\"*.ipynb'" ||
    { echo "cannot remove the fixture copies; is $APP installed debuggable?" >&2; exit 1; }
  import_fixture "$FIXTURE" "$ROW"
}

import_fixture_or_replace
launch_app

run_flow "$ROOT/.maestro/notebook-window-at-the-hidden-count.yaml" "$OUT/01-landscape/flow"
capture_reach_state "$OUT/01-landscape"

run_flow "$ROOT/.maestro/notebook-window-at-the-image-output.yaml" "$OUT/02-image/flow"
capture_reach_state "$OUT/02-image"

adb_shell settings put system accelerometer_rotation 0
adb_shell settings put system user_rotation 0
sleep 5
capture_reach_state "$OUT/03-portrait"

adb_shell settings put system user_rotation 1
adb_shell cmd uimode night yes
sleep 5
capture_reach_state "$OUT/04-dark"

echo "--- the four TalkBack names, from the dumps ---"
grep -H -E 'content-desc="(Cell output|Cell image output|270 lines hidden|Show more outputs)"' "$OUT"/*/ui.xml || true
echo "--- the list's own scroll action ---"
grep -c 'scrollable="true"' "$OUT/02-image/ui.xml" || true
echo "--- touch targets under 48dp (read_touch_targets.py, first dump only) ---"
sed -n '1,40p' "$OUT/02-image/targets.txt"
echo "evidence: $OUT"
