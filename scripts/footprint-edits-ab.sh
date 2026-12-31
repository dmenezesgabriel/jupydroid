#!/usr/bin/env bash
# The notebook's two edit readings against two builds of one app, **interleaved cycle by cycle** -
# one cycle on the first build, one on the second, and again - because a device drifts: a battery
# that warms, a page cache that fills and an `f2fs` that tidies all move a reading taken minutes
# apart, and an A-then-B run cannot tell that drift from the build.
#
#   nice -n 10 timeout 10800 scripts/footprint-edits-ab.sh <first.apk> <second.apk> [cycles]
#
# Each install is staged exactly as a Play install would be - profiles cleared, the
# `INSTALL_PROFILE` broadcast, then a `speed-profile` compile - so what differs between the two
# sides is the build and nothing else. Each cycle is one run of
# `scripts/footprint-notebook-driver.sh <label> 1`; the driver's own state names say what was
# weighed, and `03-edit-image`/`04-edit-text` are the two this script reports.
#
# The cycles of each side are then joined under one directory and reported by the shipped
# `scripts/footprint_notebook_report.py`, so the median printed here is the median of `cycles`
# readings and not of one run's three. Both the per-cycle values and the medians are printed,
# because a change smaller than the spread is not a change.
#
# Every cycle reuses the fixture the first import left (`FOOTPRINT_REUSE_FIXTURE=1`): both sides
# have to open the same tree, and an import between two cycles changes the tab it opens in.
#
# A measurement, not a gate; the output stays under the local evidence root (ADR-0132).
#
# TABLET ONLY (SM-X216B): the driver refuses anywhere else, and a cell runs.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/device-reads.sh
. "$ROOT/scripts/device-reads.sh"
ADB="${ADB:-$(command -v adb 2>/dev/null || true)}"
[ -n "$ADB" ] || ADB="$HOME/Android/Sdk/platform-tools/adb"
APP="com.jupydroid.app"
PROFILE_RECEIVER="$APP/androidx.profileinstaller.ProfileInstallReceiver"
INSTALL_PROFILE_ACTION="androidx.profileinstaller.action.INSTALL_PROFILE"

first_apk="${1:-}"
second_apk="${2:-}"
cycles="${3:-7}"
[ -n "$first_apk" ] && [ -n "$second_apk" ] || {
  echo "usage: $0 <first.apk> <second.apk> [cycles]" >&2
  exit 2
}
[[ "$cycles" =~ ^[1-9][0-9]*$ ]] || { echo "cycles must be a positive integer, got '$cycles'" >&2; exit 2; }
for apk in "$first_apk" "$second_apk"; do
  [ -f "$apk" ] || { echo "no APK at '$apk'; expected a file built by :app:assembleProfileable" >&2; exit 1; }
done

ADB_DEVICE=("$ADB")
[ -z "${ANDROID_SERIAL:-}" ] || ADB_DEVICE+=(-s "$ANDROID_SERIAL")

SERIAL="$("${ADB_DEVICE[@]}" get-serialno | tr -d '\r')"
OUT="${EVIDENCE_ROOT:-$ROOT/evidence/footprint}/edits-ab-$SERIAL-$(date +%Y%m%d-%H%M%S)"
mkdir -p "$OUT"

# One install, staged as the ship run staged both sides: the profile a Play install would compile,
# with nothing left of the last one.
install_staged() { # install_staged <apk> <side>
  local apk="$1" side="$2"
  "${ADB_DEVICE[@]}" install --no-incremental -r "$apk" >"$OUT/install-$side.txt" 2>&1 ||
    { echo "could not install '$apk'" >&2; exit 1; }
  adb_shell pm art clear-app-profiles "$APP" >"$OUT/stage-$side.txt" 2>&1 || true
  adb_shell am broadcast -a "$INSTALL_PROFILE_ACTION" -n "$PROFILE_RECEIVER" >>"$OUT/stage-$side.txt" 2>&1 || true
  adb_shell cmd package compile -f -m speed-profile "$APP" >>"$OUT/stage-$side.txt" 2>&1 || true
}

# One cycle of the driver on the build most recently installed.
one_cycle() { # one_cycle <side> <cycle>
  FOOTPRINT_REUSE_FIXTURE=1 EVIDENCE_ROOT="$OUT/sides" "$ROOT/scripts/footprint-notebook-driver.sh" "$1-$2" 1
}

for cycle in $(seq 1 "$cycles"); do
  echo "cycle $cycle: first" >&2
  install_staged "$first_apk" first
  one_cycle first "$cycle"
  echo "cycle $cycle: second" >&2
  install_staged "$second_apk" second
  one_cycle second "$cycle"
done

# One directory per side, its cycles in order, so the shipped reporter takes the median of them.
join_side() { # join_side <side>
  local side="$1"
  mkdir -p "$OUT/$side"
  for cycle in $(seq 1 "$cycles"); do
    ln -sfn "$OUT/sides/notebook-$SERIAL-$side-$cycle/cycle-1" "$OUT/$side/cycle-$cycle"
  done
}

# Every cycle's own two readings, from the same reporter over the run that measured it.
per_cycle() { # per_cycle <side>
  local side="$1" cycle report
  for cycle in $(seq 1 "$cycles"); do
    report="$(python3 "$ROOT/scripts/footprint_notebook_report.py" "$OUT/sides/notebook-$SERIAL-$side-$cycle")"
    printf '%s cycle %s: %s\n' "$side" "$cycle" \
      "$(printf '%s\n' "$report" | awk '$1 == "03-edit-image" || $1 == "04-edit-text" { printf "%s janky=%s%%  ", $1, $7 }')"
  done
}

for side in first second; do
  join_side "$side"
  python3 "$ROOT/scripts/footprint_notebook_report.py" "$OUT/$side" >"$OUT/$side-summary.txt"
  echo "== $side ($cycles cycles, medians)" >&2
  cat "$OUT/$side-summary.txt" >&2
  per_cycle "$side" | tee "$OUT/$side-cycles.txt"
done

echo "evidence: $OUT"
