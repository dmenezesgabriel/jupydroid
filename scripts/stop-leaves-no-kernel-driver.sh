#!/usr/bin/env bash
# Every stop leaves no kernel behind: the demo on the tablet.
#
# Three stops, plus the interrupt the report could have been about, each read from the wire rather
# than from the screen:
#
#   1 the first session  - a notebook in a folder, so the server's pre-started spare cannot be
#                          bound. Before this item the spare stayed in `GET api/kernels` for the
#                          Space's whole life; afterwards it is retired and one kernel is left.
#   2 the notebook stop  - ⋮ "Shut Down Kernel": no session, no kernel, no `ipykernel`.
#   3 the panel stop     - the Running panel's row stop: the same, on a fresh session.
#   4 the interrupt      - the Stop square ends the cell and **keeps** the kernel, which is what an
#                          interrupt is; the kernel is read as still answering.
#   5 the Space's Stop   - from the home, with a kernel up: no server and no process afterwards.
#   6 a fresh Space      - runs again, retires its own spare, and leaves one kernel.
#
# The readings are `GET api/kernels`, `GET api/sessions` (over `adb forward` and the token the
# server wrote into its own runtime file) and `ps -A` for `-m jupydroid_kernel`, so a kernel that
# is listed but dead, or alive but unlisted, is caught too.
#
# TABLET ONLY (`SM-X216B`): only arm64 ships a rootfs; on x86_64 `MainActivity` falls back to
# `FakeKernelGateway`, which has no kernel and no server for these readings to see.
#
# NOT A SUITE FLOW: it installs the app fresh and the parts share one app process.
#
#   scripts/stop-leaves-no-kernel-driver.sh
#
# RED on a build before ADR-0214: part 2 and part 3 end with one spare kernel still listed and its
# `ipykernel` still in `ps`. `EVIDENCE_ROOT` lets a pre-fix APK's run be kept beside the fix's.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/device-reads.sh
. "$ROOT/scripts/device-reads.sh"
# shellcheck source=scripts/device-evidence.sh
. "$ROOT/scripts/device-evidence.sh"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"
# shellcheck source=scripts/server-reads.sh
. "$ROOT/scripts/server-reads.sh"
# shellcheck source=scripts/flow-helpers.sh
. "$ROOT/scripts/flow-helpers.sh"

MODEL="$("$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B|SM-X216B) ;;
  *) echo "refused: this driver must run on the tablet (SM-X216B); this is '$MODEL'"; exit 1 ;;
esac

EVIDENCE="${EVIDENCE_ROOT:-$ROOT/evidence/jd154-stop-leaves-no-kernel}"
mkdir -p "$EVIDENCE"

mapfile -t DEVICE_ADB < <(device_adb)

# The port and token the running server wrote into its own connection file. The port is ephemeral
# (`--ServerApp.port=0`) and the token is minted per launch, so both are read, never guessed.
# One API answer, through a forward torn down after the call so a stale one cannot answer for a
# server that has since been replaced. `api_get <path> [curl args...]`.
api_request() {
  local path="$1" info port token local_port answer
  shift
  info="$(server_info)"
  [ -n "$info" ] || { echo "no jpserver-*.json under $SPACE_RUN_DIR - the server is not running" >&2; return 1; }
  port="$(printf '%s' "$info" | python3 -c 'import json,sys; print(json.load(sys.stdin)["port"])')"
  token="$(printf '%s' "$info" | python3 -c 'import json,sys; print(json.load(sys.stdin)["token"])')"

  local_port="$("${DEVICE_ADB[@]}" forward tcp:0 "tcp:$port" | tr -d '\r')"
  answer="$(curl -sS --max-time 20 -H "Authorization: token $token" "$@" "http://127.0.0.1:$local_port/$path")"
  "${DEVICE_ADB[@]}" forward --remove "tcp:$local_port" >/dev/null 2>&1 || true
  printf '%s' "$answer"
}

kernels_json() { api_request api/kernels; }
sessions_json() { api_request api/sessions; }

# The `ipykernel` processes, read off `ps` - the part a server's own list cannot lie about.
kernel_pids() {
  "${DEVICE_ADB[@]}" shell "ps -A -o PID,CMDLINE | grep -- '-m jupydroid_kernel' | grep -v grep" 2>/dev/null || true
}

# The proot tracers of the Space's server, cut before the server's own flags (its token).
require_sessions() { # require_sessions <want> <label>
  local want="$1" label="$2" body count
  body="$(sessions_json)"
  printf '%s\n' "$body" >"$EVIDENCE/sessions-$label.json"
  count="$(printf '%s' "$body" | python3 -c 'import json,sys; print(len(json.load(sys.stdin)))')"
  [ "$count" = "$want" ] || { echo "sessions at $label: $count, expected $want" >&2; return 1; }
  echo "sessions at $label: $count"
}

require_kernels() { # require_kernels <want> <label>
  local want="$1" label="$2" body count
  body="$(kernels_json)"
  printf '%s\n' "$body" >"$EVIDENCE/kernels-$label.json"
  count="$(printf '%s' "$body" | python3 -c 'import json,sys; print(len(json.load(sys.stdin)))')"
  [ "$count" = "$want" ] || {
    echo "kernels at $label: $count, expected $want - see $EVIDENCE/kernels-$label.json" >&2
    cat "$EVIDENCE/kernels-$label.json" >&2
    return 1
  }
  echo "kernels at $label: $count"
}

# The spare is a `POST api/kernels` the server makes as it connects, so it lands a moment after the
# screen that follows the connect: this waits for the count a fresh server should list instead of
# reading once and racing the start.
await_kernels() { # await_kernels <want> <label>
  local want="$1" label="$2" tries=0 body="" count=""
  while [ "$tries" -lt 15 ]; do
    body="$(kernels_json)"
    count="$(printf '%s' "$body" | python3 -c 'import json,sys; print(len(json.load(sys.stdin)))' 2>/dev/null || true)"
    [ "$count" = "$want" ] && break
    tries=$((tries + 1))
    sleep 2
  done
  printf '%s\n' "$body" >"$EVIDENCE/kernels-$label.json"
  [ "$count" = "$want" ] || {
    echo "kernels at $label: ${count:-unreadable}, expected $want - see $EVIDENCE/kernels-$label.json" >&2
    cat "$EVIDENCE/kernels-$label.json" >&2
    return 1
  }
  echo "kernels at $label: $count"
}

require_no_kernel_process() { # require_no_kernel_process <label>
  local label="$1" pids
  pids="$(kernel_pids)"
  printf '%s\n' "$pids" >"$EVIDENCE/ps-$label.txt"
  [ -z "$pids" ] && { echo "no ipykernel process after $label"; return 0; }
  echo "an ipykernel process is still alive after $label:" >&2
  printf '%s\n' "$pids" >&2
  return 1
}

require_no_server() { # require_no_server <label>
  local label="$1" seen
  seen="$(servers_in base)"
  printf '%s\n' "$seen" >"$EVIDENCE/servers-$label.txt"
  [ -z "$seen" ] && { echo "no server after $label"; return 0; }
  echo "a server is still alive after $label:" >&2
  printf '%s\n' "$seen" >&2
  return 1
}

# The interrupt's reading: one kernel, listed, and still answering `GET api/kernels/<id>`.
require_kernel_answering() { # require_kernel_answering <label>
  local label="$1" id status
  id="$(kernels_json | python3 -c 'import json,sys; rows=json.load(sys.stdin); assert len(rows)==1, rows; print(rows[0]["id"])')"
  status="$(api_request "api/kernels/$id" -o /dev/null -w '%{http_code}')"
  printf '%s\n' "$status" >"$EVIDENCE/interrupt-answer-$label.txt"
  [ "$status" = "200" ] && { echo "the interrupted kernel still answers: HTTP $status"; return 0; }
  echo "the interrupted kernel answered HTTP $status, expected 200" >&2
  return 1
}

# Every part after the first is about one process and one server; a new pid means the readings
# after it measure nothing.
require_same_app() {
  local now
  now="$(app_pid)"
  [ "$now" = "$APP_PID" ] && return 0
  echo "the app was restarted ($APP_PID -> $now); every check after this measures nothing" >&2
  return 1
}

# A UI dump beside each part's screenshots: the tree says what the frame shows.
# --- the run ------------------------------------------------------------------

fresh_install "$EVIDENCE/00-cold-install"
reset_notebooks
# `reports/` is what makes the first session unable to bind the spare: a bound kernel keeps the
# spare's root cwd, and a folder document must not write its files there (ADR-0080).
seed_file "$ROOT/.maestro/fixtures/real-kernel.ipynb" "reports/Real Kernel.ipynb"
seed_file "$ROOT/.maestro/fixtures/cell-stop.ipynb" "reports/Long Run.ipynb"

run_part_with_hierarchy "$ROOT/.maestro/stop-leaves-no-kernel-part1-open-and-run.yaml" part1-open-and-run
APP_PID="$(app_pid)"
[ -n "$APP_PID" ] || { echo "the app is not running after part 1" >&2; exit 1; }
# The red check: before ADR-0214 this is 2 - the session's kernel and the unbound spare.
require_sessions 1 "after-the-first-session" || exit 1
require_kernels 1 "after-the-first-session" || exit 1
kernel_pids >"$EVIDENCE/ps-after-the-first-session.txt"

run_part_with_hierarchy "$ROOT/.maestro/stop-leaves-no-kernel-part2-notebook-stop.yaml" part2-notebook-stop
require_same_app || exit 1
require_sessions 0 "notebook-stop" || exit 1
require_kernels 0 "notebook-stop" || exit 1
require_no_kernel_process "notebook-stop" || exit 1

# --- the Running panel's stop, with the kernel it ends read first -------------------------------
run_part_with_hierarchy "$ROOT/.maestro/stop-leaves-no-kernel-part3-the-kernel-runs.yaml" part3-the-kernel-runs
require_same_app || exit 1
require_sessions 1 "panel-stop-before" || exit 1
require_kernels 1 "panel-stop-before" || exit 1
kernel_pids >"$EVIDENCE/ps-panel-stop-before.txt"

run_part_with_hierarchy "$ROOT/.maestro/stop-leaves-no-kernel-part3-panel-stop.yaml" part3-panel-stop
require_same_app || exit 1
require_sessions 0 "panel-stop" || exit 1
require_kernels 0 "panel-stop" || exit 1
require_no_kernel_process "panel-stop" || exit 1

run_part_with_hierarchy "$ROOT/.maestro/stop-leaves-no-kernel-part4-interrupt.yaml" part4-interrupt
require_same_app || exit 1
require_sessions 1 "interrupt" || exit 1
require_kernels 1 "interrupt" || exit 1
require_kernel_answering "interrupt" || exit 1
kernel_pids >"$EVIDENCE/ps-interrupt.txt"

run_part_with_hierarchy "$ROOT/.maestro/stop-leaves-no-kernel-part5-notebook-stop.yaml" part5-notebook-stop
require_same_app || exit 1
require_sessions 0 "notebook-stop-after-interrupt" || exit 1
require_kernels 0 "notebook-stop-after-interrupt" || exit 1
require_no_kernel_process "notebook-stop-after-interrupt" || exit 1

# --- the Space's Stop, with the kernel it ends read first ---------------------------------------
run_part_with_hierarchy "$ROOT/.maestro/stop-leaves-no-kernel-part6-the-space-run.yaml" part6-the-space-run
require_same_app || exit 1
require_sessions 1 "space-stop-before" || exit 1
require_kernels 1 "space-stop-before" || exit 1
kernel_pids >"$EVIDENCE/ps-space-stop-before.txt"

run_part_with_hierarchy "$ROOT/.maestro/stop-leaves-no-kernel-part6-space-stop.yaml" part6-space-stop
require_same_app || exit 1
require_no_server "space-stop" || exit 1
require_no_kernel_process "space-stop" || exit 1

# --- a fresh server, before any notebook has asked it for a kernel ------------------------------
# A stop took the server away and Run started another, so this is what a person's Run really lists:
# one kernel the app pre-started (ADR-0080) and no session, since the Running panel lists sessions.
run_part_with_hierarchy "$ROOT/.maestro/stop-leaves-no-kernel-part7-fresh-run.yaml" part7-fresh-run
require_same_app || exit 1
require_sessions 0 "fresh-space-before-a-notebook" || exit 1
await_kernels 1 "fresh-space-before-a-notebook" || exit 1
kernel_pids >"$EVIDENCE/ps-fresh-space-before-a-notebook.txt"

# --- the menu's close-and-shut-down, with its kernel read first ---------------------------------
run_part_with_hierarchy "$ROOT/.maestro/stop-leaves-no-kernel-part8-the-kernel-runs.yaml" part8-the-kernel-runs
require_same_app || exit 1
require_sessions 1 "close-and-shut-down-before" || exit 1
require_kernels 1 "close-and-shut-down-before" || exit 1
kernel_pids >"$EVIDENCE/ps-close-and-shut-down-before.txt"

run_part_with_hierarchy "$ROOT/.maestro/stop-leaves-no-kernel-part9-close-and-shut-down.yaml" part9-close-and-shut-down
require_same_app || exit 1
require_sessions 0 "close-and-shut-down" || exit 1
require_kernels 0 "close-and-shut-down" || exit 1
require_no_kernel_process "close-and-shut-down" || exit 1

"${DEVICE_ADB[@]}" shell "run-as $APP cat $SPACE_RUN_DIR/jupyter_server.log" >"$EVIDENCE/jupyter_server.log" 2>/dev/null || true

# Leave the device as the suite found it: the server and its kernel go with the app.
"${DEVICE_ADB[@]}" shell am force-stop "$APP"

echo
echo "a stop leaves no kernel behind:"
echo "  the notebook's stop, the Running panel's stop, the Space's Stop and Close and Shut Down each"
echo "  ended a kernel that was listed and running before them; the interrupt kept its kernel, still"
echo "  answering; a fresh server lists the one kernel it pre-started and no session."
echo "Evidence: $EVIDENCE"
