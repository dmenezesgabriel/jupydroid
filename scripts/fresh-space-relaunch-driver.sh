#!/usr/bin/env bash
# The fresh-Space demo's kill and relaunch: a Space whose tree is already extracted is killed and
# relaunched, runs again, opens the same notebook and prints a value a kernel computed - and the
# files the extract wrote keep their modification times, which says nothing was unpacked again.
#
# Part 1 creates the Space and runs a cell (`fresh-space-extracts-and-runs-a-cell.yaml`); between
# the parts the app is force-stopped and logcat cleared, so part 2's log is the relaunch's alone.
#
# The tree is read through `run-as`, the app's own uid, and compared by modification time rather
# than by a count: an extract that ran again rewrites every file's second, even when it writes the
# same bytes to the same places.
#
# TABLET ONLY (SM-X216B): both parts run a cell, and only arm64 ships a rootfs - on x86_64 the app
# falls back to `FakeKernelGateway`, which echoes the cell's source back as its output.
# NOT A SUITE FLOW: it creates a Space, extracts two archives and downloads two wheels - a quarter
# of an hour of wall time that is the demo itself, not a sweep's step.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
APP="com.jupydroid.app"
SPACE="files/spaces/space-1"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"   # maestro is a JVM tool and needs JAVA_HOME too
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

OUT="$ROOT/evidence/fresh-space-relaunch"

mapfile -t DEVICE_ADB < <(device_adb)
device() { "${DEVICE_ADB[@]}" "$@"; }

# What the extract left, read as the app's own uid. The markers are the *links* the extract
# created: a regular file is stamped with the archive's own second, which a re-extract writes
# again, while a link is created now and carries the moment the extract ran.
tree_state() { # tree_state <file>
  {
    echo "== the image's link"
    device shell run-as "$APP" ls -l "$SPACE/usr/bin/python3" || echo missing
    echo "== the overlay's link"
    device shell run-as "$APP" ls -l "$SPACE/opt/gnu/python/bin/2to3" || echo missing
    echo "== the notebook part 1 wrote"
    device shell run-as "$APP" find "$SPACE/home" -name Untitled.ipynb -exec ls -l {} + || echo missing
    echo "== the extract's own stamp"
    device shell run-as "$APP" cat "$SPACE/.jupydroid/gnu-version" || echo missing
    echo "== a half extract's marker"
    device shell run-as "$APP" ls "$SPACE/.jupydroid/image-extracting" || echo absent
  } 2>&1 | tr -d '\r' >"$1"
}

fresh_install "$OUT/00-fresh-install"
run_flow "$ROOT/.maestro/fresh-space-extracts-and-runs-a-cell.yaml" "$OUT/01-extract-and-run"
tree_state "$OUT/tree-before.txt"

# The kill the demo is about: no graceful stop, the way Android ends an app.
device shell am force-stop "$APP"
device logcat -c
tree_state "$OUT/tree-after-kill.txt"

run_flow "$ROOT/.maestro/fresh-space-relaunch-runs-a-cell.yaml" "$OUT/02-relaunch-and-run"
tree_state "$OUT/tree-after-relaunch.txt"
device logcat -d -s JupydroidSpace >"$OUT/02-relaunch-and-run/logcat-space.txt" || true

# Nothing the extract wrote may have been rewritten, and no extract may have started after the kill.
# The notebook is excluded: part 2 runs a cell in it, which saves the file. What says nothing was
# unpacked again is the two links the extract created, with the second they were created at.
before="$(sed -n '/^== the image/,/^== the notebook/p' "$OUT/tree-before.txt")"
after="$(sed -n '/^== the image/,/^== the notebook/p' "$OUT/tree-after-relaunch.txt")"
if [ "$before" != "$after" ]; then
  echo "FAIL: an entry was rewritten across the relaunch" >&2
  diff <(echo "$before") <(echo "$after") >&2 || true
  exit 1
fi
if grep -q "image-extracting$" "$OUT/tree-after-kill.txt" "$OUT/tree-after-relaunch.txt"; then
  echo "FAIL: an extract had started and not finished" >&2
  exit 1
fi
# The start says "installing Space space-1" whether or not anything is extracted, so the log is
# read as a duration: the relaunch's own pair, with nothing to unpack, measured 4.1 s and 7.2 s on
# two tablet runs, while the overlay alone costs 9.6 s and the image 17.5 s to extract (ADR-0237).
# Twelve seconds is between the two: a start that also unpacked one of them cannot land there.
python3 - "$OUT/02-relaunch-and-run/logcat-space.txt" <<'PY'
import re
import sys

lines = open(sys.argv[1], encoding="utf-8", errors="replace").read().splitlines()
def seconds(prefix):
    for line in lines:
        if prefix in line:
            stamp = line.split()[1]
            hours, minutes, rest = stamp.split(":")
            return int(hours) * 3600 + int(minutes) * 60 + float(rest)
    return None

started = seconds("installing Space space-1")
listening = seconds("jupyter_server listening")
if started is None or listening is None:
    raise SystemExit("the relaunch's log does not hold both stages")
gap = listening - started
print(f"installing -> listening: {gap:.3f} s")
if gap > 12.0:
    raise SystemExit(f"the relaunch spent {gap:.1f} s between the two stages: an extract ran again")
PY

echo "=== nothing re-extracted, and the relaunched cell printed ==="
cat "$OUT/tree-after-relaunch.txt"
