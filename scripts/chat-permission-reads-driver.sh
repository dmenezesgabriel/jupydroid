#!/usr/bin/env bash
# A Chat permission prompt stays readable and answerable however long the command it asks about: the
# command wraps inside its own block, opencode's three choices keep their labels on one line at the
# side panel's width and at a `.chat` tab's, the option taken is named on a line of its own, and a
# question asked while the choice waits is queued - with its "1 queued" pill - rather than sent into
# the turn that is waiting, which the ACP client would cancel.
#
#   nice -n 10 timeout 2400 scripts/chat-permission-reads-driver.sh
#
# Part 1 asks and stops at the prompt; part 2 queues a question behind the waiting choice, answers
# the choice and waits for the agent's answer to the question; part 3 does the same in a tab. Each
# step that changes the screen is its own part, so the driver reads the window beside that step's
# frame - a dump taken only at the end describes a screen no earlier step claims.
#
# TABLET ONLY (SM-X216B): the chat is answered in a running Space's server, which only arm64 ships.
# Needs opencode installed in base (scripts/opencode-in-a-space-driver.sh).
# NOT A SUITE FLOW: it needs opencode (or Claude) signed in with a credential a person installs.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/reporting-helpers.sh
. "$ROOT/scripts/reporting-helpers.sh"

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
run_permission_part() {
  local part="$1"
  local out="$EVIDENCE/$part"
  run_flow "$ROOT/.maestro/chat-permission-reads-at-any-width-$part.yaml" "$out" || status=$?
  [ "$status" -eq 0 ] || return 0
  # What the frame and the dump have to agree on: the choices the row offers, named as a screen
  # reader reads them, with the bounds the platform reports for each.
  dump_named_bounds "$out" >/dev/null
  python3 "$ROOT/scripts/read_touch_targets.py" "$out/window.xml" "$DENSITY" >"$out/touch-targets.txt"
}

run_permission_part part1-asks
run_permission_part part2a-queues
run_permission_part part2b-chooses
run_permission_part part2c-answers
run_permission_part part3a-in-a-tab
run_permission_part part3b-chooses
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
# And the queued question was answered: the pill going away says only that it was sent, which is the
# half of the report that was missing. The agent's own turn after it holds text or a tool call.
python3 -I - "$EVIDENCE/untitled.chat" <<'PY'
import json
import sys

messages = json.load(open(sys.argv[1], encoding="utf-8"))["messages"]
asked = [index for index, message in enumerate(messages) if message.get("body") == "is it working?"]
if not asked:
    sys.exit("untitled.chat holds no 'is it working?' turn: the queued question is not in it")
answered = [message for message in messages[asked[-1] + 1:] if message.get("body") or message.get("tool_calls")]
if not answered:
    sys.exit("the queued question was sent and no turn answers it")
print("the queued question is answered by the agent's next turn")
PY
echo "server log: $requests permission requests; the transcript names the option chosen, and answers the question queued behind it."
