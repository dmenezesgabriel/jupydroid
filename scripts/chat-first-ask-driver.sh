#!/usr/bin/env bash
# **A chat's first ask gets its notebook tool even when it is sent the moment Chat is ready.**
#
# The server answers `api/status` before `jupyter_server_mcp` has bound its port: on the tablet the
# MCP port bound 9.75 s after the first answer (the server's own log), and opencode connects every
# MCP server inside `session/new` and keeps no client for one that refused. So an ask sent in that
# window used to lose `insert_cell` for its whole session. This flow asks at once, with no wait for
# the MCP port, and the driver proves the ask really landed inside the window before checking what
# the agent did with it.
#
#   nice -n 10 timeout 2400 scripts/chat-first-ask-driver.sh
#
# Needs opencode installed in base (scripts/opencode-in-a-space-driver.sh) and signed in by a
# person from base's terminal (`opencode console login`) - their own credential, which no script
# types.
#
# Exits non-zero:
# - if a flow fails;
# - unless the ACP session was created after the MCP port bound, so the agent was never handed a
#   server that was not listening (scripts/chat_first_ask_reads.py, which also prints where the ask
#   sat relative to the bind);
# - unless the chat holds a completed insert_cell call that returned add-cell's "code cell added
#   successfully" (scripts/chat_tool_call_reads.py);
# - unless untitled.ipynb was saved with print(42) above x = 1 (scripts/notebook_cell_reads.py).
# The screen alone cannot settle the last two, because the question shows print(42) as well.
#
# The ask deliberately waits for nothing: it is sent the moment the new chat has its agent, which is
# the closest the app lets a person ask. Measured on the tablet, that is still seconds after the
# MCP port bound - the chat's socket, the personas and opencode's own startup are slower than the
# MCP load - so the reader reports the gap rather than demanding the ask came first.
#
# TABLET ONLY (SM-X216B): the chat is answered in a running Space's server, which only arm64 ships.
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

EVIDENCE="$ROOT/evidence/chat-first-ask"
FLOWS="$ROOT/.maestro/chat-first-ask"
# registerAddCellCommand's message, jupyterlab-ai-commands@2743d32 src/notebook-commands.ts, which
# extensions/ai/src/main/java/com/jupydroid/extensions/ai/data/http/NotebookLabCommands.kt answers with.
ADDED="code cell added successfully"
# opencode titles an MCP tool's call `<server>_<tool>`.
INSERT_CELL_TITLE="Jupyter_MCP_Server_insert_cell"

mapfile -t DEVICE_ADB < <(device_adb)

trap 'restore_rotation; close_forward' EXIT


require_installed_app
"${DEVICE_ADB[@]}" shell "run-as $APP test -x files/spaces/base/usr/local/bin/opencode" ||
  fail "opencode is not installed in base: run scripts/opencode-in-a-space-driver.sh first"
# The dot directories stay, and opencode's sign-in with them (`~/.local/share/opencode`).
reset_notebooks
seed_notebook "$ROOT/.maestro/fixtures/agent-insert-cell-lands.ipynb" untitled
# A settings file would add its servers beside the built-in one.
"${DEVICE_ADB[@]}" shell "run-as $APP rm -f \"$NOTEBOOK_DIR/.jupyter/mcp_settings.json\""
"${DEVICE_ADB[@]}" shell "run-as $APP sh -c 'rm -f $SPACE_RUN_DIR/jupyter_server.log $SPACE_RUN_DIR/jpserver-mcp-*.json'"
rotate_to 1

run_flow "$FLOWS-part1-open.yaml" "$EVIDENCE/open" || fail "part 1 failed"
# No wait for the MCP port: part 2 asks as soon as Chat is ready, which is the window under test.
run_flow "$FLOWS-part2-ask.yaml" "$EVIDENCE/ask" || fail "the ask's flow failed"

# The turn's end is the chat file's own answer, not Stop: an agent that fails before writing raises
# no Stop, so a wait on it would pass before either. A tool call's message is written when the turn
# finishes, and the driver checks it below.
await_answer() { # await_answer <dest> <seconds>
  local dest="$1" deadline=$((SECONDS + $2)) chat
  while [ "$SECONDS" -lt "$deadline" ]; do
    chat="$("${DEVICE_ADB[@]}" shell "run-as $APP cat \"$NOTEBOOK_DIR/untitled.chat\"" 2>/dev/null | tr -d '\r')"
    if printf '%s' "$chat" | python3 -c 'import json, sys; m = json.load(sys.stdin)["messages"]; sys.exit(0 if any(str(x.get("sender", "")).startswith("jupyter-ai-personas::") for x in m) else 1)' 2>/dev/null; then
      printf '%s' "$chat" >"$dest"
      return 0
    fi
    sleep 2
  done
  return 1
}
await_answer "$EVIDENCE/untitled.chat" 300 || fail "no agent answer reached untitled.chat within 300 s"
run_flow "$FLOWS-part3-answer.yaml" "$EVIDENCE/answer" || fail "part 3 failed"

pull_server_log "$EVIDENCE/jupyter_server.log"
"${DEVICE_ADB[@]}" shell "run-as $APP cat \"$NOTEBOOK_DIR/untitled.ipynb\"" | tr -d '\r' >"$EVIDENCE/untitled.ipynb"

grep -n "✅ MCP server started on port\\|ACP client session for" "$EVIDENCE/jupyter_server.log" ||
  fail "the server log carries neither the MCP bind nor the ACP session"

python3 "$ROOT/scripts/chat_first_ask_reads.py" "$EVIDENCE/jupyter_server.log" "$EVIDENCE/untitled.chat" ||
  fail "the ACP session was created before the MCP port bound, so the agent got a dead URL"
python3 "$ROOT/scripts/chat_tool_call_reads.py" called-with "$EVIDENCE/untitled.chat" "$INSERT_CELL_TITLE" "$ADDED" ||
  fail "the chat holds no completed insert_cell call returning '$ADDED'"
python3 "$ROOT/scripts/notebook_cell_reads.py" "$EVIDENCE/untitled.ipynb" 'code:print(42)' 'code:x = 1' ||
  fail "untitled.ipynb is not a cell of exactly print(42) above one of x = 1"
