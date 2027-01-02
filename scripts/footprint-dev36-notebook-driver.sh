#!/usr/bin/env bash
# Boots the x86_64 emulator cold, installs the debug APK, seeds the notebook fixture into the
# workspace and runs the J2 driver's UI half on it. The guest has no arm64 Space, so the cell-run
# state is skipped there; that state is the tablet's.
#
#   devjob scripts/footprint-dev36-notebook-driver.sh <label> [cycles]
#
# Run it through `devjob`: it starts the emulator, and the job is what kills what a boot leaves
# behind. The APK is the one `:app:assembleDebug` last built; this driver installs, never builds.
#
# A measurement, not a gate. The output stays under the local evidence root and is never committed.
# NOT A SUITE FLOW: it needs a required positional argument that names its mode or evidence.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LABEL="${1:-}"
CYCLES="${2:-3}"
[ -n "$LABEL" ] || { echo "usage: $0 <label> [cycles]" >&2; exit 2; }
[[ "$CYCLES" =~ ^[1-9][0-9]*$ ]] || { echo "cycles must be a positive integer, got '$CYCLES'" >&2; exit 2; }

# The seeding helpers, which are the one place that knows where the workspace lives. Maestro is
# never run here; the helpers are adb + run-as, which the debug build allows.
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"
# shellcheck source=scripts/dev36.sh
. "$ROOT/scripts/dev36.sh"

OUT="${EVIDENCE_ROOT:-$ROOT/evidence/footprint}/dev36-notebook-$LABEL"
mkdir -p "$OUT"
trap dev36_stop EXIT

dev36_start "$OUT/emulator.log"
dev36_prepare_display
dev36_install_debug_apk "$OUT/install.txt"

# The seeding helpers reach adb without `-s` (maestro does not honour ANDROID_SERIAL, but adb does),
# and the tablet is still attached.
export ANDROID_SERIAL="$DEV36_SERIAL"

reset_notebooks

# `seed_notebook` hands the fixture to the device as a base64 argument, which the 310 KB notebook
# is far too big for (`Argument list too long`). The bytes go over stdin instead, into the file
# `run-as` opens on the app's side.
seed_large_notebook() { # seed_large_notebook <fixture> <name>
  local fixture="$1"
  local name="$2"
  local remote="$NOTEBOOK_DIR/$name.ipynb"
  "$ADB" -s "$DEV36_SERIAL" shell am force-stop "$APP"
  "$ADB" -s "$DEV36_SERIAL" shell run-as "$APP" mkdir -p "$NOTEBOOK_DIR"
  "$ADB" -s "$DEV36_SERIAL" shell "run-as $APP sh -c 'cat > \"$remote\"'" <"$fixture"
  "$ADB" -s "$DEV36_SERIAL" shell "run-as $APP test -s \"$remote\"" ||
    { echo "fixture did not land at $remote"; exit 1; }
}

seed_large_notebook "$ROOT/.maestro/fixtures/footprint-notebook.ipynb" "Footprint Notebook"

EVIDENCE_ROOT="$OUT" ANDROID_SERIAL="$DEV36_SERIAL" FOOTPRINT_FIXTURE_SEEDED=1 \
  "$ROOT/scripts/footprint-notebook-driver.sh" "$LABEL" "$CYCLES"
echo "evidence: $OUT"
