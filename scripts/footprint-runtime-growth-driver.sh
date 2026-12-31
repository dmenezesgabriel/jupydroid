#!/usr/bin/env bash
# J5's second half, weighed on the tablet: what the Space's interpreter pays to import its runtime,
# and what its writable directories gain across cycles - including a server killed by a force-stop
# instead of the Space's own Stop.
#
#   ANDROID_SERIAL=<serial> scripts/footprint-runtime-growth-driver.sh <label> [cycles]
#
# The installed release is not debuggable, so neither `run-as` nor the Space's own runtime directory
# can be read from the host. Both readings are taken from inside the Space by the notebook fixture
# (`scripts/make_footprint_growth_notebook.py`): its first cell prints `du -sk` over the directories
# `SpaceDirs.kt` provisions and the names the server left in `run/`; its second prints the port and
# token the running server wrote into `run/jpserver-<pid>.json`, then three `-X importtime` profiles
# of the interpreter importing `jupyter_server.serverapp` and `jupyter_ai_acp_client`. The host
# forwards the port and transfers the profiles through the server's contents API, then reads them
# with the existing `read_import_profile.py`.
#
# **A measurement, not a gate** (ADR-0067), and the output stays under the local evidence root
# (ADR-0132). Nothing on screen changes, so there is no Maestro flow; the app is driven with real
# `adb` input and every state is captured as a screenshot and a UI dump.
#
# `<cycles>` is the number of cycles the series opens with (default 3, and it must be odd). The
# cycles alternate: an odd one ends with the Space's own Stop, an even one with a force-stop that
# kills the server, so every start after a kill reads what `SpaceDirs.clearRuntime()` left it
# (ADR-0128). A kill cycle and the recovery cycle follow, so the output holds `<cycles>+2` readings
# and the last two are always a kill and the start that proves its clear. The fixture is imported
# once; the cell prints when its run started, so the output a previous cycle saved in the notebook is
# never read as this cycle's. No device is rebooted, powered off or wiped: the tablet is the user's
# own.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/device-reads.sh
. "$ROOT/scripts/device-reads.sh"
# shellcheck source=scripts/reporting-helpers.sh
. "$ROOT/scripts/reporting-helpers.sh"
ADB="${ADB:-$(command -v adb 2> /dev/null || true)}"
[ -n "$ADB" ] || ADB="$HOME/Android/Sdk/platform-tools/adb"
APP="com.jupydroid.app"
ACTIVITY="$APP/.MainActivity"
FIXTURE="$ROOT/.maestro/fixtures/footprint-growth.ipynb"
ROW="Footprint Growth.ipynb"
GROWTH_LABEL="# runtime-growth:"
LABEL="${1:-}"
CYCLES="${2:-3}"
OPEN_TIMEOUT_SECONDS="${OPEN_TIMEOUT_SECONDS:-180}"
RUN_TIMEOUT_SECONDS="${RUN_TIMEOUT_SECONDS:-600}"

[ -n "$LABEL" ] || { echo "usage: $0 <label> [cycles]" >&2; exit 2; }
[[ "$CYCLES" =~ ^[1-9][0-9]*$ ]] || { echo "cycles must be a positive integer, got '$CYCLES'" >&2; exit 2; }
[ $((CYCLES % 2)) -eq 1 ] || { echo "cycles must be odd so the series ends on the Space's own Stop, got '$CYCLES'" >&2; exit 2; }
[ -f "$FIXTURE" ] || { echo "no fixture at $FIXTURE; expected scripts/make_footprint_growth_notebook.py to have written it" >&2; exit 1; }

ADB_DEVICE=("$ADB")
[ -z "${ANDROID_SERIAL:-}" ] || ADB_DEVICE+=(-s "$ANDROID_SERIAL")

SERIAL="$("${ADB_DEVICE[@]}" get-serialno | tr -d '\r')"
MODEL="$(adb_shell -n getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B|SM-X216B) ;;
  *) fail "refused: $MODEL has no arm64 Space rootfs; a cell run there echoes its source (ADR-0003)" ;;
esac

OUT="${EVIDENCE_ROOT:-$ROOT/evidence/footprint}/runtime-growth-$SERIAL-$LABEL"
WORK="$OUT/.work"
# Every cycle profiles the interpreter; the last graceful cycle's third run is the steady table.
IMPORT_CYCLE="$CYCLES"
mkdir -p "$OUT" "$WORK"

{
  echo "serial=$SERIAL"
  adb_shell -n getprop ro.product.model
  adb_shell -n getprop ro.product.cpu.abi
  adb_shell -n getprop ro.build.version.sdk
  adb_shell -n getprop ro.build.type
  adb_shell -n dumpsys package "$APP" | grep -m1 versionName
  echo "commit=$(git -C "$ROOT" rev-parse HEAD)"
} | tr -d '\r' >"$OUT/device.txt"
# Recorded, not changed: this driver sets no device setting, so there is nothing to restore.
for name in user_rotation accelerometer_rotation font_scale; do
  printf '%s=%s\n' "$name" "$(adb_shell -n settings get system "$name" | tr -d '\r')"
done >"$OUT/settings-before.txt"
adb_shell -n wm size | tr -d '\r' >"$OUT/wm-size.txt"
adb_shell -n wm density | tr -d '\r' >"$OUT/wm-density.txt"
# The swipe coordinates come from the logical frame, not `wm size`: the tablet's natural frame is
# portrait and the app runs rotated, so a physical-size y would fall outside the window.
read -r SCREEN_W SCREEN_H < <(
  adb_shell -n dumpsys display | sed -n 's/.*logicalFrame=Rect(0, 0 - \([0-9]*\), \([0-9]*\)).*/\1 \2/p' | head -1
)
[[ "$SCREEN_W" =~ ^[1-9][0-9]*$ && "$SCREEN_H" =~ ^[1-9][0-9]*$ ]] ||
  fail "no logical frame from dumpsys display; got '${SCREEN_W:-}'x'${SCREEN_H:-}'"
SWIPE_X=$((SCREEN_W / 2))
SWIPE_TOP=$((SCREEN_H / 5))
SWIPE_BOTTOM=$((SCREEN_H * 4 / 5))
printf 'screen=%sx%s\n' "$SCREEN_W" "$SCREEN_H" >>"$OUT/device.txt"

# --- the shared node readers, Spaces navigation and fixture import ----------------------------

# shellcheck source=scripts/footprint-ui.sh
. "$ROOT/scripts/footprint-ui.sh"
# shellcheck source=scripts/footprint-space.sh
. "$ROOT/scripts/footprint-space.sh"
# shellcheck source=scripts/footprint-notebook.sh
. "$ROOT/scripts/footprint-notebook.sh"
# shellcheck source=scripts/footprint-runtime.sh
. "$ROOT/scripts/footprint-runtime.sh"

# --- the host side of the contents-API transfer ----------------------------------------------

FORWARDED_PORT=""
close_forward() {
  [ -z "$FORWARDED_PORT" ] || "${ADB_DEVICE[@]}" forward --remove "tcp:$FORWARDED_PORT" > /dev/null 2>&1 || true
  FORWARDED_PORT=""
}
trap close_forward EXIT

capture_state() { # capture_state <path-without-extension> - the frame and the tree at one moment
  "${ADB_DEVICE[@]}" exec-out screencap -p >"$1.png"
  dump_ui "$1.xml" || true
}

focus_cell() { # focus_cell <source-label> - the cell's EditText takes the input, scrolling to it
  local label="$1" center
  for _ in 1 2 3 4 5 6; do
    if center="$(center_of "$label" --on-screen)"; then
      tap_center "$center"
      sleep 0.7
      if center_of "$label" --focused > /dev/null; then
        return 0
      fi
    fi
    adb_shell -n input swipe "$SWIPE_X" "$SWIPE_BOTTOM" "$SWIPE_X" "$SWIPE_TOP" 250 > /dev/null
    sleep 0.4
  done
  return 1
}

is_this_run() { # is_this_run <cell-file> <start-epoch> - fresh RUN-AT and the last marker present
  PYTHONPATH="$ROOT/scripts" python3 -c \
    'import sys; from read_cell_run import run_at_of
text = open(sys.argv[1], encoding="utf-8").read()
sys.exit(0 if run_at_of(text) >= int(sys.argv[2]) and "IMPORT-PROFILE-END" in text else 1)' \
    "$1" "$2"
}

run_growth_cell() { # run_growth_cell <cycle-dir> - Ctrl+Enter, then this run's own output
  local dir="$1" start waited=0
  # A saved output from an earlier cycle is on screen before the new run replaces it; the cell's
  # own RUN-AT line is what tells the driver the output is this run's and not the one before it.
  start="$(( $(adb_shell -n date +%s | tr -d '\r') - 1 ))"
  hide_keyboard || true
  focus_cell "$GROWTH_LABEL" || fail "the $GROWTH_LABEL cell never took input"
  adb_shell -n input keycombination 113 66 > /dev/null
  # The keyboard covers the cell and its output; the run continues without it.
  hide_keyboard || true
  while [ "$waited" -lt "$RUN_TIMEOUT_SECONDS" ]; do
    if dump_ui "$dir/04-growth-output.xml" &&
      python3 "$ROOT/scripts/ui_node_text.py" "$dir/04-growth-output.xml" "SPACE-API" --text-view >"$dir/cell.txt" 2> /dev/null &&
      is_this_run "$dir/cell.txt" "$start"; then
      "${ADB_DEVICE[@]}" exec-out screencap -p >"$dir/04-growth-output.png"
      return 0
    fi
    adb_shell -n input swipe "$SWIPE_X" "$SWIPE_BOTTOM" "$SWIPE_X" "$SWIPE_TOP" 250 > /dev/null
    sleep 3
    waited=$((waited + 3))
  done
  capture_state "$dir/failed-import-profile-end"
  return 1
}

read_api() { # read_api <cell-file> - "port token" from the line the cell printed
  PYTHONPATH="$ROOT/scripts" python3 -c \
    'import sys; from read_space_api import api_of; api = api_of(open(sys.argv[1], encoding="utf-8").read()); print(api.port, api.token)' \
    "$1"
}

fetch_profiles() { # fetch_profiles <cycle-dir> - three profiles through /api/contents, then delete them
  local dir="$1" port token run
  read -r port token < <(read_api "$dir/cell.txt") || fail "no SPACE-API line in $dir/cell.txt"
  FORWARDED_PORT="$("${ADB_DEVICE[@]}" forward tcp:0 "tcp:$port" | tr -d '\r')"
  echo "server on device port $port, forwarded to 127.0.0.1:$FORWARDED_PORT" | tee "$OUT/forward.txt"
  for run in 1 2 3; do
    curl -sS -f --max-time 120 -H "Authorization: token $token" \
      "http://127.0.0.1:$FORWARDED_PORT/api/contents/footprint-importtime-$run.txt?content=1" \
      -o "$dir/importtime-$run.json" || fail "the contents API never served footprint-importtime-$run.txt"
    PYTHONPATH="$ROOT/scripts" python3 -c \
      'import json, sys; open(sys.argv[2], "w", encoding="utf-8").write(json.load(open(sys.argv[1], encoding="utf-8"))["content"])' \
      "$dir/importtime-$run.json" "$dir/importtime-$run.txt"
    curl -sS -f -X DELETE -H "Authorization: token $token" \
      "http://127.0.0.1:$FORWARDED_PORT/api/contents/footprint-importtime-$run.txt" -o /dev/null ||
      echo "could not delete footprint-importtime-$run.txt from the workspace" >&2
  done
  close_forward
}

read_profiles() { # read_profiles <cycle-dir> - the existing reader over each run and root
  local dir="$1" run root table
  for run in 1 2 3; do
    for root in jupyter_server.serverapp jupyter_ai_acp_client; do
      table="$dir/import-profile-$(printf '%s' "$root" | tr . -)-run-$run.txt"
      python3 "$ROOT/scripts/read_import_profile.py" "$dir/importtime-$run.txt" "$root" >"$table" 2>&1 ||
        echo "no $root line in run $run; the profile is $table" >&2
    done
  done
}

# --- one runtime cycle ------------------------------------------------------------------------

run_cycle() { # run_cycle <n> - one runtime, its directories read, then the Space's Stop or a kill
  local number="$1" dir="$OUT/cycle-$1"
  mkdir -p "$dir"
  echo "=== cycle $number: launch, Run, notebook, the growth cell ===" >&2
  launch_app
  ensure_spaces_home || fail "the Spaces home never came back after launch"
  capture_state "$dir/01-spaces-home"
  # The moment this start is asked for: every entry a start leaves in run/ must be stamped after it.
  echo "START-EPOCH $(adb_shell -n date +%s | tr -d '\r')" >"$dir/START-EPOCH"
  open_notebook "$ROW" || fail "$ROW never opened after base started"
  capture_state "$dir/03-notebook"
  run_growth_cell "$dir" || fail "the growth cell never printed this run's blocks"
  echo "=== cycle $number: the contents-API transfer ===" >&2
  fetch_profiles "$dir" || fail "the profiles never reached the host"
  read_profiles "$dir"
  adb_shell -n dumpsys diskstats >"$dir/diskstats.txt"
  adb_shell -n logcat -d >"$dir/logcat.txt" 2> /dev/null || true
  # Even cycles end killed, so the next start is the reading that proves the clear.
  if [ $((number % 2)) -eq 0 ]; then
    echo "force-stop" >"$dir/ended.txt"
    echo "=== cycle $number: a killed server (force-stop) ===" >&2
    kill_base
    return 0
  fi
  echo "stop" >"$dir/ended.txt"
  stop_base || fail "the Space never stopped; Run never came back"
  settle_after_stop
}

# --- preparation: the fixture in the Space's workspace, with nothing else running --------------

echo "preparing $ROW in the Space's workspace; no device reset" >&2
launch_app
ensure_spaces_home || fail "the Spaces home never came back before the import"
refresh_fixture "$FIXTURE" "$ROW"
require_clean_processes "the preparation"

for cycle in $(seq 1 $((CYCLES + 2))); do
  run_cycle "$cycle"
done

python3 "$ROOT/scripts/read_runtime_growth.py" "$OUT" >"$OUT/summary-growth.txt"
{
  echo "import profile: $IMPORT_CYCLE/importtime-<run>.txt, read by scripts/read_import_profile.py"
  for run in 1 2 3; do
    head -1 "$OUT/cycle-$IMPORT_CYCLE/import-profile-jupyter_server-serverapp-run-$run.txt" 2> /dev/null ||
      echo "run $run: no jupyter_server.serverapp table"
  done
  echo
  cat "$OUT/cycle-$IMPORT_CYCLE/import-profile-jupyter_server-serverapp-run-3.txt" 2> /dev/null || true
  echo
  cat "$OUT/cycle-$IMPORT_CYCLE/import-profile-jupyter_ai_acp_client-run-3.txt" 2> /dev/null ||
    echo "jupyter_ai_acp_client: no table; the import cell's return code says why"
} >"$OUT/summary-import.txt"
cat "$OUT/summary-growth.txt" "$OUT/summary-import.txt" >"$OUT/summary.txt"
cat "$OUT/summary.txt"

# The import cell printed one live credential on its SPACE-API line; the evidence is local
# (ADR-0132) and is scrubbed before it can be committed.
python3 "$ROOT/scripts/scrub_device_secrets.py" "$OUT" > /dev/null
echo "evidence: $OUT"
