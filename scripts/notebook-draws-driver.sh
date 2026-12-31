#!/usr/bin/env bash
# The notebook-drawing demo: the footprint fixture is imported through the app's own VIEW door, a
# seeded copy is opened and scrolled, and every screen position is captured - the stream cut to its
# head, count and tail, an image output, the HTML table, and the bottom with the top cell disposed.
#
#   ANDROID_SERIAL=<serial> scripts/notebook-draws-driver.sh [label]
#
# The flow draws stored outputs, so it runs on any device; the item's numbers (open, scroll, a
# keystroke, a run, idle) are the tablet's and come from
# `scripts/footprint-notebook-driver.sh <label> 3`, which is what the demo's table cites.
#
# Imported rather than seeded: the fixture carries stored images, and `run-as` seeding passes the
# notebook on `adb shell`'s command line, which the base64 payload overruns. The VIEW door is the
# path the installed app has, and it deletes only this fixture's previous row - a Space's other
# notebooks stay.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/device-reads.sh
. "$ROOT/scripts/device-reads.sh"
# shellcheck source=scripts/reporting-helpers.sh
. "$ROOT/scripts/reporting-helpers.sh"
ADB="${ADB:-$(command -v adb 2>/dev/null || true)}"
[ -n "$ADB" ] || ADB="$HOME/Android/Sdk/platform-tools/adb"
APP="com.jupydroid.app"
ACTIVITY="$APP/.MainActivity"
FIXTURE="$ROOT/.maestro/fixtures/footprint-notebook.ipynb"
ROW="Footprint Notebook.ipynb"
FLOW="$ROOT/.maestro/notebook-draws-what-is-on-screen.yaml"
LABEL="${1:-$(date +%Y%m%dT%H%M%S)}"
OPEN_TIMEOUT_SECONDS="${OPEN_TIMEOUT_SECONDS:-300}"
OUT="${EVIDENCE_ROOT:-$ROOT/evidence}/notebook-draws/${ANDROID_SERIAL:-device}-$LABEL"
WORK="$OUT/.work"
mkdir -p "$OUT" "$WORK"

ADB_DEVICE=("$ADB")
[ -z "${ANDROID_SERIAL:-}" ] || ADB_DEVICE+=(-s "$ANDROID_SERIAL")

# The window's current logical frame, which the file-list swipe rides; `wm size` prints the natural
# orientation and the tablet runs landscape.
read -r SCREEN_W SCREEN_H < <(
  adb_shell dumpsys display | sed -n 's/.*logicalFrame=Rect(0, 0 - \([0-9]*\), \([0-9]*\)).*/\1 \2/p' | head -1
)
[[ "$SCREEN_W" =~ ^[1-9][0-9]*$ && "$SCREEN_H" =~ ^[1-9][0-9]*$ ]] ||
  fail "no logical frame from dumpsys display; got '${SCREEN_W:-}'x'${SCREEN_H:-}'"

# shellcheck source=scripts/footprint-ui.sh
. "$ROOT/scripts/footprint-ui.sh"
# shellcheck source=scripts/footprint-space.sh
. "$ROOT/scripts/footprint-space.sh"
# shellcheck source=scripts/footprint-notebook.sh
. "$ROOT/scripts/footprint-notebook.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

# Which build the frames belong to: a cached `assembleDebug` and a stale APK are the same install
# from the outside, and an installed build that cannot be dated makes the frames unfalsifiable.
installed_build() {
  {
    echo "name $APP"
    # `sed -n`, not `grep -m1`: the first match closing the pipe early sends `dumpsys` SIGPIPE,
    # and under `pipefail` that 141 is the script's own exit - the same race `newest_run_dir`
    # documents. `sed` reads to the end.
    "$ADB" shell dumpsys package "$APP" | tr -d '\r' |
      grep -E 'versionName=|lastUpdateTime=|DEBUGGABLE' | sed -n '1,3p'
  } >"$1"
}

clean_fixture() {
  adb_shell am force-stop "$APP"
  adb_shell "run-as $APP sh -c 'cd files/spaces/base/home/jupydroid 2>/dev/null && rm -f \"Footprint Notebook\"*.ipynb'" ||
    fail "cannot remove the fixture copy; is $APP installed debuggable?"
}

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"

clean_fixture
import_fixture "$FIXTURE" "$ROW"
launch_app
installed_build "$OUT/installed.txt"
run_flow "$FLOW" "$OUT"
echo "evidence: $OUT"
