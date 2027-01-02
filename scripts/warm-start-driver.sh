#!/usr/bin/env bash
# **A Space's warm boot, five times over, as the pairs the app's own logcat carries.** One flow run
# is one Stop and one Run, so each capture holds exactly one `starting jupyter_server for Space base`
# → `jupyter_server listening on …` pair; `scripts/cold_path_report.py --pairs` prints every pair
# and their median: the reading a Space's Run is held to before and after a change.
#
#   nice -n 10 timeout 3600 scripts/warm-start-driver.sh [--starts 5]
#
# The installed build is the one measured: the driver records `libproot.so`'s digest and the APK
# path beside the captures, so a reading is never quoted against a build nobody can name.
#
# TABLET ONLY (SM-X216B): a Space's server exists only under arm64.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/reporting-helpers.sh
. "$ROOT/scripts/reporting-helpers.sh"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

EVIDENCE="${EVIDENCE:-$ROOT/evidence/jd144-warm-start}"
FLOW="$ROOT/.maestro/space-stop-run-once.yaml"
STARTS=5


while [ $# -gt 0 ]; do
  case "$1" in
    --starts)
      [ $# -ge 2 ] || fail "--starts needs a count; got no value"
      STARTS="$2"
      shift 2
      ;;
    *) fail "unknown argument '$1'; expected --starts <n>" ;;
  esac
done

MODEL="$("$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B | SM-X216B) ;;
  *) fail "refused: this driver must run on the tablet (SM-X216B); this is '$MODEL'" ;;
esac
[ -f "$FLOW" ] || fail "no flow at $FLOW"
mkdir -p "$EVIDENCE"

APK_PATH="$("$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell pm path "$APP" | tr -d '\r' | sed 's/package://' | head -1)"
[ -n "$APK_PATH" ] || fail "the app is not installed; install a debug build first"
{
  echo "apk: $APK_PATH"
  "$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell "sha256sum $(dirname "$APK_PATH")/lib/arm64/libproot.so" | tr -d '\r'
} >"$EVIDENCE/installed.txt"

for index in $(seq 1 "$STARTS"); do
  echo "==> warm start $index of $STARTS"
  run_flow "$FLOW" "$EVIDENCE/start-$index" || fail "start $index's flow failed"
  # A launch that restores a Space can auto-start it before the flow's Stop, so a capture may hold
  # more than one pair; `--pairs` reads the last, which is the flow's Run.
  starts="$(grep -c "starting jupyter_server for Space base" "$EVIDENCE/start-$index/logcat.txt" || true)"
  [ "$starts" -ge 1 ] || fail "start $index's capture holds no start: $EVIDENCE/start-$index/logcat.txt"
done

# shellcheck disable=SC2086  # the glob is the list of captures, one directory per start
python3 "$ROOT/scripts/cold_path_report.py" --pairs "$EVIDENCE"/start-*/logcat.txt | tee "$EVIDENCE/pairs.tsv"
echo "$EVIDENCE"
