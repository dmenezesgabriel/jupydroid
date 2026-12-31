#!/usr/bin/env bash
# Sourced by the drivers, and by the device-side proot probes. Not executable on its own.
#
# The reporting every driver shares: ending a run with a message, writing a line to an evidence log,
# and recording a command's output as evidence. One copy means one behaviour across the drivers that
# used to carry their own.
#
#   . "$ROOT/scripts/reporting-helpers.sh"
#   record "$EVIDENCE/disk.txt" "the notebook is on disk"
#   capture "$CAPTURES" "the device" "$ADB" shell nproc
#   fail "the notebook is missing"

fail() { # fail <message...>
  printf '%s\n' "$*" >&2
  exit 1
}

record() { # record <file> <line>
  printf '%s\n' "$2" | tee -a "$1"
}

capture() { # capture <file> <label> <command...>
  local file="$1" label="$2" status=0
  shift 2
  {
    echo "# $label"
    "$@" 2>&1 || status=$?
    echo "(exit $status)"
    echo
  } >>"$file"
}
