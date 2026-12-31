#!/usr/bin/env bash
# A Space's row says how big it is, and the figure is that Space's own tree: the home draws it at a
# cold launch, and this driver holds it to the bytes `run-as` sums under `files/spaces/base`, then
# kills and relaunches the app to show the row reads it again and the launch re-creates no scratch.
#
#   ANDROID_SERIAL=<serial> scripts/space-size-driver.sh <label>
#
# The row's figure is a snapshot and a count of apparent bytes, not a live gauge and not what a
# delete would free; the disk reading beside it is the same quantity the port sums, which is why the
# two are compared rather than `du -sk`'s allocated blocks (ADR-0204).
#
# TABLET ONLY: the row weighs a real Space's tree, and only arm64 ships one - on x86_64
# MainActivity falls back to the fakes, so a figure there reads base's fake tree (ADR-0003).
#
# It sets no device setting, so there is nothing to restore; what it read is recorded beside its
# evidence. NOT A SUITE FLOW: it force-stops the app, which a flow running after it would inherit.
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
SCRATCH="files/spaces/$SPACE_ROW_SPACE/tmp"

[ -n "$LABEL" ] || { echo "usage: $0 <label>" >&2; exit 2; }

EVIDENCE="$ROOT/evidence/space-size/$LABEL"
mkdir -p "$EVIDENCE"


# The adb binary with this device's `-s`, for the host-side subcommands (`get-serialno` is not a
# shell command on the device).
adb_host() {
  local adb
  mapfile -t adb < <(device_adb)
  "${adb[@]}" "$@"
}

adb_shell() {
  local adb
  mapfile -t adb < <(device_adb)
  "${adb[@]}" shell "$@"
}

# What the Space's scratch holds, without a timestamp: a launch must re-create nothing, so the two
# captures are compared rather than read by eye.
capture_scratch() { # capture_scratch <file>
  {
    space_run_as "ls -A $SCRATCH"
    echo "entries: $(space_run_as "ls -A $SCRATCH | wc -l" | tr -d ' \r')"
  } >"$1"
}

# The row's figure against the tree, once per state, and the two numbers into the summary.
weigh_row() { # weigh_row <state> <evidence dir>
  local state="$1" dir="$2" bytes files="$2/01-disk-regular-files.txt"
  wait_for_row "$dir/02-row.xml" || fail "no reading on the row after $state (see $dir)"
  bytes="$(space_disk_bytes "$SPACE_ROW_SPACE" "$files")"
  row_holds_tree "$dir/02-row.xml" "$SPACE_ROW_SPACE" "$bytes" 2>&1 |
    tee "$dir/03-row-and-tree.txt" || fail "the row after $state does not read the tree (see $dir)"
  printf '%s: %s B over %s regular files\n' \
    "$state" "$bytes" "$(wc -l <"$files" | tr -d ' ')" >>"$EVIDENCE/summary.txt"
}

SERIAL="$(adb_host get-serialno | tr -d '\r')"
MODEL="$(adb_shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B | SM-X216B) ;;
  *) fail "refused: $MODEL has no arm64 Space rootfs; a launch there weighs the fake (ADR-0003)" ;;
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

echo "cold launch: the row's figure against the tree" >&2
run_flow "$ROOT/.maestro/space-size.yaml" "$EVIDENCE/launch" || exit 1
weigh_row "the launch" "$EVIDENCE/launch"

echo "kill and relaunch: read again, and no scratch re-created" >&2
capture_scratch "$EVIDENCE/02-scratch-before-the-relaunch.txt"
adb_shell am force-stop "$APP"
run_flow "$ROOT/.maestro/space-size.yaml" "$EVIDENCE/relaunch" || exit 1
weigh_row "the relaunch" "$EVIDENCE/relaunch"
capture_scratch "$EVIDENCE/03-scratch-after-the-relaunch.txt"
diff "$EVIDENCE/02-scratch-before-the-relaunch.txt" "$EVIDENCE/03-scratch-after-the-relaunch.txt" ||
  fail "the relaunch wrote to the scratch; expected the listing it found"

# The device is left the way it was found: base stopped, on the Spaces home.
adb_shell am force-stop "$APP"
for name in user_rotation accelerometer_rotation font_scale; do
  printf '%s=%s\n' "$name" "$(adb_shell settings get system "$name" | tr -d '\r')"
done >"$EVIDENCE/settings-after.txt"
cat "$EVIDENCE/summary.txt"
echo "the row reads the Space's tree at a launch and again after a relaunch, and the launch writes no scratch"
