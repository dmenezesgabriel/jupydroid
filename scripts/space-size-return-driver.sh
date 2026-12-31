#!/usr/bin/env bash
# A Space's row keeps the figure it was read to when the home is shown again: walking into the
# Space and coming back re-weighs nothing, so a return never walks a tree that already holds a
# reading. The tree is grown by exactly 64 MiB while the workspace is open, and the row is held to
# the bytes read before the walk - a re-weigh would read the grown tree and miss by megabytes
# (`read_space_size_row.py`, ADR-0204).
#
#   ANDROID_SERIAL=<serial> scripts/space-size-return-driver.sh <label>
#
# The Stop that follows is the control: an act is the moment that Space's tree may have moved, so
# it re-weighs the grown tree and the row is held to that reading too. It also leaves base stopped,
# the state this driver requires and leaves behind.
#
# TABLET ONLY: the row weighs a real Space's tree, and only arm64 ships one - on x86_64
# MainActivity falls back to the fakes, so a figure there reads base's fake tree (ADR-0003).
#
# It sets no device setting, so there is nothing to restore; what it read is recorded beside its
# evidence. NOT A SUITE FLOW: it writes 64 MiB into base's scratch and force-stops the app.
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
GROWN_FILE="files/spaces/$SPACE_ROW_SPACE/tmp/space-size-return.bin"
GROWN_BYTES=67108864
# The start clears stale `run/` entries, so the tree is the file minus whatever it cleared; the
# file is charged in full and must remain the change the return would have seen.
START_CLEANUP_BOUND=1048576

[ -n "$LABEL" ] || { echo "usage: $0 <label>" >&2; exit 2; }
EVIDENCE="$ROOT/evidence/space-size-return/$LABEL"
mkdir -p "$EVIDENCE"


# The adb binary with this device's `-s`, for the host-side subcommands and the shell.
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

# The 64 MiB the return must not see, and the app's process (which carries the server this run
# started), removed whether the run passed or not.
cleanup() {
  space_run_as "rm -f $GROWN_FILE" >/dev/null 2>&1 || true
  adb_shell am force-stop "$APP" >/dev/null 2>&1 || true
}
trap cleanup EXIT

# Writes the file through the app's own uid, the same access the disk reading already uses.
grow_the_tree() {
  space_run_as "dd if=/dev/zero of=$GROWN_FILE bs=1048576 count=64" >/dev/null 2>&1 ||
    fail "could not write $GROWN_BYTES bytes to $GROWN_FILE"
}

# The row in [dump] against [bytes], into the evidence and out to the terminal either way.
weigh_row() { # weigh_row <dump file> <bytes> <proof file>
  wait_for_row "$1" || fail "no reading on the row (see $1)"
  row_holds_tree "$1" "$SPACE_ROW_SPACE" "$2" 2>&1 | tee "$3" ||
    fail "the row does not read $2 B (see $3)"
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
BEFORE="$(space_disk_bytes "$SPACE_ROW_SPACE" "$EVIDENCE/01-disk-before-the-walk.txt")"
weigh_row "$EVIDENCE/launch/row.xml" "$BEFORE" "$EVIDENCE/02-row-at-launch-and-tree.txt"
printf 'at launch: %s B\n' "$BEFORE" >>"$EVIDENCE/summary.txt"

echo "into the Space, and 64 MiB written under its own tree" >&2
run_flow "$ROOT/.maestro/open-base-space.yaml" "$EVIDENCE/inside" || exit 1
grow_the_tree
FILE_BYTES="$(space_run_as "stat -c %s $GROWN_FILE" | tr -d '\r')"
[ "$FILE_BYTES" = "$GROWN_BYTES" ] || fail "'$GROWN_FILE' holds $FILE_BYTES B, expected $GROWN_BYTES"
GROWN="$(space_disk_bytes "$SPACE_ROW_SPACE" "$EVIDENCE/03-disk-while-grown.txt")"
[ "$((BEFORE + GROWN_BYTES - GROWN))" -lt "$START_CLEANUP_BOUND" ] ||
  fail "the tree reads $GROWN B, expected the $GROWN_BYTES B file less under $START_CLEANUP_BOUND B the start cleared"
printf 'while grown: %s B (+%s B: the file less what the start cleared)\n' \
  "$GROWN" "$((GROWN - BEFORE))" >>"$EVIDENCE/summary.txt"

echo "back at the home: the row must still read the tree as it was" >&2
run_flow "$ROOT/.maestro/space-size-return.yaml" "$EVIDENCE/return" || exit 1
weigh_row "$EVIDENCE/return/row-return.xml" "$BEFORE" "$EVIDENCE/04-row-on-return-and-tree.txt"

echo "an act re-weighs: Stop must read the grown tree" >&2
run_flow "$ROOT/.maestro/space-scratch-stop.yaml" "$EVIDENCE/stop" || exit 1
AFTER="$(space_disk_bytes "$SPACE_ROW_SPACE" "$EVIDENCE/06-disk-after-the-stop.txt")"
[ "$((BEFORE + GROWN_BYTES - AFTER))" -lt "$START_CLEANUP_BOUND" ] ||
  fail "the tree reads $AFTER B after the stop, expected the $GROWN_BYTES B file less under $START_CLEANUP_BOUND B the start cleared"
weigh_row "$EVIDENCE/stop/row-after-the-act.xml" "$AFTER" "$EVIDENCE/07-row-after-the-act-and-tree.txt"
printf 'after the act: %s B (+%s B)\n' "$AFTER" "$((AFTER - BEFORE))" >>"$EVIDENCE/summary.txt"

cleanup
SETTLED="$(space_disk_bytes "$SPACE_ROW_SPACE" "$EVIDENCE/09-disk-after-cleanup.txt")"
printf "cleaned up: %s B (%s B of the Space's own log left behind)\n" \
  "$SETTLED" "$((SETTLED - BEFORE))" >>"$EVIDENCE/summary.txt"

# The device is left the way it was found: base stopped, the app not running, no 64 MiB file.
adb_shell am force-stop "$APP"
for name in user_rotation accelerometer_rotation font_scale; do
  printf '%s=%s\n' "$name" "$(adb_shell settings get system "$name" | tr -d '\r')"
done >"$EVIDENCE/settings-after.txt"
cat "$EVIDENCE/summary.txt"
echo "a return from a Space kept the figure it had and walked no tree again; the act after it re-read the grown tree"
