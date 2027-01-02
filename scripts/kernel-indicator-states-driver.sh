#!/usr/bin/env bash
# The kernel indicator, driven against a real kernel.
#
# TABLET ONLY (SM-X216B). The claim is that the state follows a kernel - No Kernel, then Starting
# while the server comes up and the kernel is spawned, then Busy for as long as the cell sleeps,
# then Idle. On the x86_64 emulator MainActivity falls back to FakeKernelGateway, which opens no
# session at all: every one of the four would be a fiction, and the flow would go green against it.
# The layout half is kernel-indicator-narrow-driver.sh, which runs no cell.
#
# **Two parts, because Starting is a window rather than a state a poll can wait for.** Part one
# opens the notebook and backgrounds the app; this waits out the idle backstop, which stops base's
# server with the document still open; part two resumes without stopping the app, so its Run pays
# the whole bring-up - server boot, session POST, kernel spawn - inside the connect. A longer
# timeout is not an answer: a state that lasts under a second has to be made to last.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"
# shellcheck source=scripts/space-server.sh
. "$ROOT/scripts/space-server.sh"
mapfile -t DEVICE_ADB < <(device_adb)

EVIDENCE="$ROOT/evidence/kernel-indicator-states"
# The idle backstop's condition is ~30 s of nothing running; the poll gives it margin rather than
# sleeping a guess, and prints what it saw when the timeout comes first.
await_no_server() { # await_no_server <timeout-s>
  local waited=0
  while [ "$waited" -lt "$1" ]; do
    [ -z "$(proot_pid)" ] && { echo "base's jupyter_server stopped after ~${waited}s idle"; return 0; }
    sleep 2
    waited=$((waited + 2))
  done
  echo "base's jupyter_server still up after $1s - the run would bind a warm kernel" >&2
  return 1
}

reset_notebooks
seed_notebook "$ROOT/.maestro/fixtures/kernel-indicator-states.ipynb" "Kernel Indicator"
run_flow "$ROOT/.maestro/kernel-indicator-states-part1-open.yaml" "$EVIDENCE/part1-open"
await_no_server 90
run_flow "$ROOT/.maestro/kernel-indicator-states-part2-states.yaml" "$EVIDENCE/part2-states"
