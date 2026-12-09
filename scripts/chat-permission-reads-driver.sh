#!/usr/bin/env bash
# A Chat permission prompt stays readable and answerable however long the command it asks about: the
# command wraps inside its own block, opencode's three choices keep their labels on one line at the
# side panel's width and at a `.chat` tab's, the option taken is named on a line of its own, and a
# question asked while the choice waits is queued - with its "1 queued" pill - rather than sent into
# the turn that is waiting, which the ACP client would cancel.
#
#   nice -n 10 timeout 2400 scripts/chat-permission-reads-driver.sh
#
# Part 1 asks and stops at the prompt; part 2 queues a question and answers the choice; part 3 does
# the same in a tab. The driver reads the window at the prompt (a UI dump and the touch targets the
# platform reports) and pulls the server's log, so the frames have numbers beside them. Exits
# non-zero if a flow fails, or unless the server logged a permission request per part.
#
# TABLET ONLY (SM-X216B): the chat is answered in a running Space's server, which only arm64 ships.
# Needs opencode installed in base (scripts/opencode-in-a-space-driver.sh).
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"
# shellcheck source=scripts/rotation-reads.sh
. "$ROOT/scripts/rotation-reads.sh"
# shellcheck source=scripts/space-server.sh
. "$ROOT/scripts/space-server.sh"

EVIDENCE="$ROOT/evidence/chat-permission-reads"
# SM-X216B reports 240 dpi, which is what read_touch_targets.py converts the dump's pixels with.
DENSITY=240
# The panel's request and the tab's: part 2 answers the one part 1 left waiting.
REQUESTS=2
# Where JupydroidApplication keeps base's queued questions, which outlive a notebook directory's clean.
QUEUED="files/chat-queues/base.json"

mapfile -t DEVICE_ADB < <(device_adb)

trap 'restore_rotation; close_forward' EXIT

fail() { echo "$1" >&2; exit 1; }

require_installed_app
"${DEVICE_ADB[@]}" shell "run-as $APP test -x files/spaces/base/usr/local/bin/opencode" ||
  fail "opencode is not installed in base: run scripts/opencode-in-a-space-driver.sh first"
# A stopped app first: it rewrites its chat and its queue while it runs, so a clean taken under it
# does not survive. The previous run's transcript carries a request nobody answered, and every
# `.*Allow\?` below would then match that row and pass against it.
"${DEVICE_ADB[@]}" shell am force-stop "$APP"
# The dot directories stay, and opencode's sign-in with them (`~/.local/share/opencode`).
reset_notebooks
"${DEVICE_ADB[@]}" shell "run-as $APP rm -f $QUEUED $SPACE_RUN_DIR/jupyter_server.log"
"${DEVICE_ADB[@]}" shell "run-as $APP test -e \"$NOTEBOOK_DIR/untitled.chat\"" &&
  fail "untitled.chat survived the clean: this run would read the last one's transcript"
rotate_to 1

status=0
run_part() {
  local part="$1"
  local out="$EVIDENCE/$part"
  run_flow "$ROOT/.maestro/chat-permission-reads-at-any-width-$part.yaml" "$out" || status=$?
  [ "$status" -eq 0 ] || return 0
  # What the frame and the dump have to agree on: the choices the row offers, named as a screen
  # reader reads them, with the bounds the platform reports for each.
  dump_named_bounds "$out" >/dev/null
  python3 "$ROOT/scripts/read_touch_targets.py" "$out/window.xml" "$DENSITY" >"$out/touch-targets.txt"
}

run_part part1-asks
run_part part2-queues-and-answers
run_part part3-in-a-tab

pull_server_log "$EVIDENCE/jupyter_server.log"
"${DEVICE_ADB[@]}" shell "run-as $APP cat \"$NOTEBOOK_DIR/untitled.chat\"" | tr -d '\r' >"$EVIDENCE/untitled.chat"
[ "$status" -eq 0 ] || fail "a flow failed ($status)"

requests="$(grep -c 'request_permission: CALLED' "$EVIDENCE/jupyter_server.log" || true)"
[ "$requests" -ge "$REQUESTS" ] ||
  fail "the server logged $requests permission requests, fewer than the $REQUESTS the flows answered"
# The choice the transcript holds is the one named on screen, so the row could not have come from a
# frame drawn before the answer.
grep -q 'Allow once' "$EVIDENCE/untitled.chat" ||
  fail "untitled.chat names no chosen option: $(wc -c <"$EVIDENCE/untitled.chat") bytes"
echo "server log: $requests permission requests; the transcript names the option chosen."
