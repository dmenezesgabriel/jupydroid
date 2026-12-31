#!/usr/bin/env bash
# Sourced by the drivers. Not executable on its own.
#
# The reads of a running Space's server and root every driver shares: its connection file, its
# process lines, its pids, and a command inside Thesis's root. One copy means one behaviour
# across the drivers that used to carry their own.
#
#   . "$ROOT/scripts/server-reads.sh"
#   expect_servers base 1
#   in_thesis 'ls usr/local/share/jupyter/kernels'
#
# The caller sets APP, and THESIS where in_thesis is used; ADB is set by maestro-run.sh or the
# driver.

# shellcheck disable=SC2154  # the caller's APP and THESIS
# shellcheck source=scripts/device-reads.sh
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/device-reads.sh"

# Where the server writes its connection file and its log, inside base.
SPACE_RUN_DIR="files/spaces/base/run"

# The port and token the running server wrote into its own connection file; both are per launch.
# `jpserver-<pid>.json` only: jupyter-server-mcp writes `jpserver-mcp-<pid>.json` beside it
# (jupyter-server-mcp@d1823a5 `jupyter_server_mcp/runtime.py`), as `JupyterRuntimeFile` says.
server_info() {
  adb_shell "run-as $APP sh -c 'cat $SPACE_RUN_DIR/jpserver-[0-9]*.json'" 2>/dev/null | tr -d '\r'
}

# The proot tracer of each Space's server: one line per server naming its root. Cut at the
# server's own flags, which carry its token (JupyterServerLauncher), so none reaches evidence.
servers() {
  adb_shell "ps -A -o PID,PPID,RSS,CMDLINE" | grep 'libproot.so .*-m jupyter_server' |
    sed 's/ --ServerApp.ip=.*//' || true
}

servers_in() { # servers_in <space-id> - only the servers under that Space
  servers | grep -- "files/spaces/$1 " || true
}

servers_under() { # servers_under <space-id> - the server count under that Space
  servers_in "$1" | grep -c . || true
}

expect_servers() { # expect_servers <space-id> <count>
  local seen
  seen="$(servers_under "$1")"
  [ "$seen" = "$2" ] || fail "expected $2 server(s) under $1, saw $seen"
}

server_pids() { # the pid of every jupyter_server process, empty when none runs
  adb_shell "ps -A -o PID,CMDLINE | grep -- '-m jupyter_server' | grep -v grep" 2>/dev/null |
    awk '{print $1}' || true
}

in_thesis() { # in_thesis <command> - run [command] in the app's shell inside Thesis's root
  adb_shell "run-as $APP sh -c 'cd $THESIS && $1'" | tr -d '\r'
}
