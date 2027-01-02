#!/usr/bin/env bash
# The demo: a file or a notebook renamed while its tab sits beneath a terminal takes its new
# name. `second.py` is renamed from its own tab and `second.ipynb` from the explorer's row, each
# beneath a terminal; the strip, Open Tabs and the disk read the new names. The renamed file's tab
# opens on the moved file and an edit saves to the new path only. After a force-stop - which
# clears saved state, so no tab is restored - the explorer lists the new names and the file opens
# holding the edit.
#
#   scripts/renamed-tab-demo-driver.sh
#
# Exits non-zero if a flow fails, the strip still reads an old name, an old path is on disk, the
# edit misses the new path, or the process changes before the force-stop.
#
# The terminal runs the Space's real shell, so this goes on the arm64 tablet.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/device-reads.sh
. "$ROOT/scripts/device-reads.sh"
# shellcheck source=scripts/reporting-helpers.sh
. "$ROOT/scripts/reporting-helpers.sh"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"
# shellcheck source=scripts/flow-helpers.sh
. "$ROOT/scripts/flow-helpers.sh"
# shellcheck source=scripts/rotation-reads.sh
. "$ROOT/scripts/rotation-reads.sh"

EVIDENCE="$ROOT/evidence/renamed-tab-demo"
FLOWS="$ROOT/.maestro/renamed-tab-demo"
FILE="second.py"
NOTEBOOK="second"
RENAMED_FILE="renamed.py"
RENAMED_NOTEBOOK="renamed-notebook.ipynb"
TYPED="saved_to_the_new_path"
export MAESTRO_FILE="$FILE" MAESTRO_NOTEBOOK="$NOTEBOOK.ipynb" MAESTRO_TYPED="$TYPED"
export MAESTRO_RENAMED_FILE_STEM="${RENAMED_FILE%.py}" MAESTRO_RENAMED_NOTEBOOK_STEM="${RENAMED_NOTEBOOK%.ipynb}"

trap restore_rotation EXIT

listing() { "${adb[@]}" shell "run-as $APP ls '$NOTEBOOK_DIR'" | tr -d '\r' | tr '\n' ' '; }

# The strip as the window reports it, and the workspace as the disk holds it.
record_reads() { # record_reads <when>
  record "$EVIDENCE/disk.txt" "tabs $1, left to right: $(tab_order)"
  record "$EVIDENCE/disk.txt" "workspace on disk $1: $(listing)"
}

# A name the strip or the disk must no longer carry.
require_gone() { # require_gone <old name> <reading>
  [[ " $2 " != *" $1"[,\ ]* ]] || fail "'$1' is still there: $2"
}

# A fresh workspace with a file and a notebook, landscape.
cold_start_renamed_tab() {
  cold_start
  seed_file "$ROOT/.maestro/fixtures/second.py" "$FILE"
  seed_notebook "$ROOT/.maestro/fixtures/tabs-first.ipynb" "$NOTEBOOK"
  rotate_to 1
}

# The file renamed from its tab beneath the terminal.
file_renamed_beneath() {
  run_part "$FLOWS-file.yaml" part1-file
  started_pid="$(app_pid)"
  record_reads "after the file's rename"
  require_gone "$FILE" "$(tab_order)"
  require_gone "$FILE" "$(listing)"
}

# The notebook renamed from the explorer's row beneath the terminal.
notebook_renamed_beneath() {
  run_part "$FLOWS-notebook.yaml" part2-notebook
  record_reads "after the notebook's rename"
  require_gone "$NOTEBOOK.ipynb" "$(tab_order)"
  require_gone "$NOTEBOOK.ipynb" "$(listing)"
}

# The renamed tab opens on the moved file, and an edit lands at the new path only.
edit_saves_to_new_path() {
  run_part "$FLOWS-edit.yaml" part3-edit
  wait_for_workspace_text "$RENAMED_FILE" "$TYPED" || fail "the edit never reached $RENAMED_FILE"
  require_workspace_absent "$FILE" || fail "the edit wrote $FILE back into existence"
  record "$EVIDENCE/disk.txt" "$RENAMED_FILE after the edit: $(read_on_disk "$RENAMED_FILE" | tr '\n' ' ')"
  record "$EVIDENCE/disk.txt" "workspace on disk after the edit: $(listing)"
  [ "$(app_pid)" = "$started_pid" ] || fail "the process was restarted; the renames measured nothing"
  record "$EVIDENCE/disk.txt" "app pid through the turn: $started_pid"
}

# A force-stop, and the file and its reopened tab carry the new name.
relaunched() {
  "${adb[@]}" shell am force-stop "$APP"
  run_part "$FLOWS-relaunched.yaml" part4-relaunched
  record "$EVIDENCE/disk.txt" "app pid after the force-stop: $(app_pid)"
  record_reads "after the relaunch"
}

mkdir -p "$EVIDENCE"
rm -f "$EVIDENCE/disk.txt"
cold_start_renamed_tab
file_renamed_beneath
notebook_renamed_beneath
edit_saves_to_new_path
relaunched
