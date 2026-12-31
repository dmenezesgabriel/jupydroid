#!/usr/bin/env bash
# A Space's runtime environment is its own - proven on the tablet.
#
# TABLET ONLY (SM-X216B). Only arm64 ships a rootfs; on the x86_64 emulator every Space process
# is a fake and a green run would prove nothing (ADR-0003).
#
# This item changes no pixels, so the proof is the runtime itself plus two flow re-runs:
#
#   1. `files/spaces/space-1` is removed, so the Space under test starts as nothing but the
#      `config.json` PerSpaceRuntimeDeviceTest seeds - never provisioned ahead of time.
#   2. `am instrument` runs PerSpaceRuntimeDeviceTest in the app process (where seccomp applies):
#      space-1's server, kernel, shell and pylsp each say where they write, and base still runs.
#      `am instrument`, not `connectedDebugAndroidTest`, which uninstalls the app the flows need.
#   3. The test removes the image it seeded in `@AfterClass` (1.6 GB cannot be left on a shared
#      device), so its assertions are the gate for the tree, `run/`, the server log and the
#      kernel's account of itself; the log lines those assertions print are pulled instead.
#   4. space-packages's `jupydroid-env pip install` re-runs with space-1 on disk beside base: the
#      package lands in base's kernel user base only.
#   5. space-python re-runs: base's kernel and terminal still work through the generalised runtime.
#
#   ANDROID_SERIAL=<tablet> scripts/per-space-runtime-driver.sh
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/device-reads.sh
. "$ROOT/scripts/device-reads.sh"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

MODEL="$("$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B|SM-X216B) ;;
  *) echo "refused: this driver must run on the tablet (SM-X216B); this is '$MODEL'"; exit 1 ;;
esac

OUT="$ROOT/evidence/per-space-runtime"
SPACE_ONE="files/spaces/space-1"
TEST_CLASS="com.jupydroid.app.data.space.PerSpaceRuntimeDeviceTest"
RUNNER="com.jupydroid.app.test/androidx.test.runner.AndroidJUnitRunner"
mkdir -p "$OUT"
mapfile -t DEVICE_ADB < <(device_adb)

require_installed_app
echo "=== per-Space runtime, on $MODEL ==="

# 1. A clean slate: space-1 absent, so the test's seed is the only thing in it.
in_app "rm -rf $SPACE_ONE"
in_app "ls files/spaces/" > "$OUT/spaces-before.txt"
echo "--- spaces before ---"; cat "$OUT/spaces-before.txt"

# 2. The runtime claims, in the app process.
"${DEVICE_ADB[@]}" shell am instrument -w -e class "$TEST_CLASS" "$RUNNER" 2>&1 | tee "$OUT/instrumentation.txt"

# 3. What the test proved, as it printed it: its assertions land on logcat, and the image it seeded
#    is removed by its own `@AfterClass`.
"${DEVICE_ADB[@]}" logcat -d -s JupydroidSpace > "$OUT/space-logcat.txt" || true
grep -E "space-1 (kernel|shell)|space run: SpaceProcessRun" "$OUT/space-logcat.txt" | tail -20 | tee "$OUT/space-1-claims.txt" || true

# 4 and 5. The two base flows, re-run under this item's name with space-1 on disk beside base -
# config.json alone, the shape `DiskSpaceRepository.create` leaves and all its scan needs
# (ADR-0010) - so the leak check below reads a Space that exists rather than an absent path.
in_app "mkdir -p $SPACE_ONE && echo \"{\\\"name\\\":\\\"Space 1\\\"}\" > $SPACE_ONE/config.json"
in_app "cat $SPACE_ONE/config.json" > "$OUT/space-1-config.json"
EVIDENCE_ROOT="$OUT/space-packages" "$ROOT/scripts/space-packages-driver.sh"
EVIDENCE_ROOT="$OUT/space-python" "$ROOT/scripts/space-python-driver.sh"
# Searched from the Space's root: space-1 here is config-only, so its pkgs/ dirs do not exist, and
# `find` failing on a path that was never provisioned is not a leak. Any `tabulate*` anywhere in
# space-1 is - the install belongs to base's kernel user base alone.
in_app "find $SPACE_ONE -name \"tabulate*\"" > "$OUT/space-1-tabulate.txt" || true

fail=0
if grep -q "OK (" "$OUT/instrumentation.txt"; then
  echo "PASS: PerSpaceRuntimeDeviceTest green on device"
else
  echo "FAIL: PerSpaceRuntimeDeviceTest did not pass"; fail=1;
fi
grep -q "^space-1$" "$OUT/spaces-before.txt" &&
  { echo "FAIL: space-1 was on disk before the test seeded it"; fail=1; } ||
  echo "PASS: space-1 absent before the test"
if grep -q "\"name\": *\"Space 1\"" "$OUT/space-1-config.json"; then
  echo "PASS: space-1 on disk beside base while the flows ran"
else
  echo "FAIL: space-1 was not seeded for the flow half"; fail=1
fi
[ -s "$OUT/space-1-tabulate.txt" ] &&
  { echo "FAIL: base's pip install leaked into space-1: $(cat "$OUT/space-1-tabulate.txt")"; fail=1; } ||
  echo "PASS: base's install stayed out of space-1/pkgs and space-1/pkgs-gnu"

# The device is left as this driver found it: the second Space was seeded for the flows only.
in_app "rm -rf $SPACE_ONE"
exit "$fail"
