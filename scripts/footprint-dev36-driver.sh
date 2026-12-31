#!/usr/bin/env bash
# Boots the x86_64 emulator cold, installs the debug APK, runs the cold-path measurement on it and
# stops the emulator. The guest has no arm64 Space, so this measures the UI path only; a cell run
# remains the tablet's.
#
#   devjob scripts/footprint-dev36-driver.sh <label> [runs]
#
# Run it through `devjob`: it starts the emulator, and the job is what kills what a boot leaves
# behind. The APK is the one `:app:assembleDebug` last built; this driver installs, never builds.
#
# A measurement, not a gate. The output stays under the local evidence root and is never committed.
# NOT A SUITE FLOW: it needs a required positional argument that names its mode or evidence.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
LABEL="${1:-}"
RUNS="${2:-5}"
[ -n "$LABEL" ] || { echo "usage: $0 <label> [runs]" >&2; exit 2; }
[[ "$RUNS" =~ ^[1-9][0-9]*$ ]] || { echo "runs must be a positive integer, got '$RUNS'" >&2; exit 2; }

# shellcheck source=scripts/dev36.sh
. "$ROOT/scripts/dev36.sh"

OUT="${EVIDENCE_ROOT:-$ROOT/evidence/footprint}/dev36-$LABEL"
mkdir -p "$OUT"
trap dev36_stop EXIT

dev36_start "$OUT/emulator.log"
dev36_prepare_display
dev36_install_debug_apk "$OUT/install.txt"

EVIDENCE_ROOT="$OUT" ANDROID_SERIAL="$DEV36_SERIAL" "$ROOT/scripts/footprint-cold-path-driver.sh" "$LABEL" "$RUNS"
echo "evidence: $OUT"
