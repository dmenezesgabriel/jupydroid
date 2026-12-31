#!/usr/bin/env bash
# A start empties a Space's scratch: `files/spaces/base/tmp` holds a marker and a dead run's
# `proot-*` directory before the start, and neither is there afterwards. The home row's figure is
# held to the same Space's tree after each start and stop (`scripts/space-size-row.sh`), because
# "the row still reads its size" is a claim about what the number stands for.
#
#   ANDROID_SERIAL=<serial> scripts/space-scratch-driver.sh <label> [cycles]
#
# The driver seeds the scratch through `run-as` (the debug build is debuggable), starts base with a
# real tap in `.maestro/space-scratch.yaml`, reads the disk back, then stops it with
# `space-scratch-stop.yaml`. Reading the disk beside the screen is the point: a row that says
# Running does not prove what the start did to `tmp/`.
#
# TABLET ONLY: nothing here runs a cell, but a start is a real `jupyter_server` under the Space's
# rootfs, and only arm64 ships one - on x86_64 MainActivity falls back to the fakes (ADR-0003).
#
# It sets no device setting, so there is nothing to restore; what it read is recorded.
# NOT A SUITE FLOW: it stops base, which a flow running after it would inherit.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/reporting-helpers.sh
. "$ROOT/scripts/reporting-helpers.sh"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"
# shellcheck source=scripts/space-size-row.sh
. "$ROOT/scripts/space-size-row.sh"

LABEL="${1:-}"
CYCLES="${2:-3}"
SCRATCH="files/spaces/base/tmp"
MARKER="$SCRATCH/scratch-marker"
STALE="$SCRATCH/proot-999-AAAAAA"

[ -n "$LABEL" ] || { echo "usage: $0 <label> [cycles]" >&2; exit 2; }
[[ "$CYCLES" =~ ^[1-9][0-9]*$ ]] || { echo "cycles must be a positive integer, got '$CYCLES'" >&2; exit 2; }

EVIDENCE="$ROOT/evidence/space-scratch/$LABEL"
mkdir -p "$EVIDENCE"


adb_shell() {
  local adb
  mapfile -t adb < <(device_adb)
  "${adb[@]}" shell "$@"
}

# The adb binary with this device's `-s`, for the host-side subcommands (`get-serialno` is not a
# shell command on the device).
adb_host() {
  local adb
  mapfile -t adb < <(device_adb)
  "${adb[@]}" "$@"
}

# What the scratch holds right now: the listing, its size and the number of entries.
capture_tmp() { # capture_tmp <file>
  {
    echo "# $(date -Iseconds)"
    space_run_as "ls -A $SCRATCH" || true
    echo "# entries: $(space_run_as "ls -A $SCRATCH | wc -l")"
    space_run_as "du -sk $SCRATCH" || true
  } >"$1"
}

# The home row's figure beside the scratch, after [when] moved the tree: "the row still reads its
# size" is a claim about the reading, and a screenshot cannot say what the figure stands for.
hold_row() { # hold_row <evidence dir> <when>
  local bytes
  wait_for_row "$1/row.xml" || fail "no reading on the row after $2 (see $1)"
  bytes="$(space_disk_bytes "$SPACE_ROW_SPACE" "$1/disk-regular-files.txt")"
  row_holds_tree "$1/row.xml" "$SPACE_ROW_SPACE" "$bytes" 2>&1 | tee "$1/row-and-tree.txt" ||
    fail "the row after $2 does not read the tree (see $1)"
  printf '  row after %s: %s\n' "$2" "$(cat "$1/row-and-tree.txt")" >>"$EVIDENCE/summary.txt"
}

# The claim: an entry the start should have removed is gone from the app's disk.
require_absent() { # require_absent <relative path>
  if space_run_as "test -e $1"; then
    fail "$1 survived the start; expected an empty scratch"
  fi
  echo "$1 gone, as a start leaves it"
}

SERIAL="$(adb_host get-serialno | tr -d '\r')"
MODEL="$(adb_shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B | SM-X216B) ;;
  *) fail "refused: $MODEL has no arm64 Space rootfs; a start there is the fake (ADR-0003)" ;;
esac

{
  echo "serial $SERIAL"
  echo "model $MODEL"
  echo "commit $(git -C "$ROOT" rev-parse HEAD)"
} >"$EVIDENCE/device.txt"
# Recorded, not changed: this driver sets no device setting, so there is nothing to restore.
for name in user_rotation accelerometer_rotation font_scale; do
  printf '%s=%s\n' "$name" "$(adb_shell settings get system "$name" | tr -d '\r')"
done >"$EVIDENCE/settings-before.txt"

require_installed_app
adb_shell am force-stop "$APP"
: >"$EVIDENCE/summary.txt"

for cycle in $(seq 1 "$CYCLES"); do
  dir="$EVIDENCE/cycle-$cycle"
  mkdir -p "$dir"
  echo "cycle $cycle: seeding the scratch and starting base" >&2

  # A dead run's residue: proot's own temp directory, and a file the app never wrote.
  space_run_as "mkdir -p $STALE && echo seeded > $STALE/bind && echo seeded > $MARKER"
  capture_tmp "$dir/01-tmp-before.txt"
  before="$(space_run_as "du -sk $SCRATCH" | tr -d '\r' | awk '{ print $1 }')"

  run_flow "$ROOT/.maestro/space-scratch.yaml" "$dir/start" || exit 1
  capture_tmp "$dir/02-tmp-after-the-start.txt"
  require_absent "$MARKER"
  require_absent "$STALE"
  after="$(space_run_as "du -sk $SCRATCH" | tr -d '\r' | awk '{ print $1 }')"
  entries="$(space_run_as "ls -A $SCRATCH | wc -l" | tr -d ' \r')"
  hold_row "$dir/start" "the start"

  run_flow "$ROOT/.maestro/space-scratch-stop.yaml" "$dir/stop" || exit 1
  capture_tmp "$dir/03-tmp-after-the-stop.txt"
  hold_row "$dir/stop" "the stop"

  printf 'cycle %s: %s KiB seeded, %s KiB after the start, %s entries after the start\n' \
    "$cycle" "$before" "$after" "$entries" >>"$EVIDENCE/summary.txt"
done

# The device is left as it was found: base stopped, on the Spaces home.
adb_shell am force-stop "$APP"
for name in user_rotation accelerometer_rotation font_scale; do
  printf '%s=%s\n' "$name" "$(adb_shell settings get system "$name" | tr -d '\r')"
done >"$EVIDENCE/settings-after.txt"
cat "$EVIDENCE/summary.txt"
echo "every start left the Space's scratch empty of what a dead run put there"
