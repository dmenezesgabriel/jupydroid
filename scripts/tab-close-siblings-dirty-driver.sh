#!/usr/bin/env bash
# A tab's menu closes the tabs beside it: with autosave off, a terminal, a.py, b.py (edited) and
# c.py are opened in that order. a.py's Close Tabs to Right closes c.py while dirty b.py asks and
# Cancel keeps it; the terminal's Close All Other Tabs asks again, and Discard leaves the terminal
# alone. b.py on disk still holds what was seeded.
#
#   scripts/tab-close-siblings-dirty-driver.sh
#
# Runs no cell; driven on the arm64 tablet beside the rest of this item's evidence.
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

EVIDENCE="${EVIDENCE:-$ROOT/evidence/tab-close-siblings-dirty}"

trap restore_rotation EXIT


mkdir -p "$EVIDENCE"
rm -f "$EVIDENCE/disk.txt"
reset_notebooks
# Autosave off, base64 for `close-gate-driver.sh`'s reason: `adb shell` eats the quotes.
payload="$(printf '%s' '{"autosaveEnabled":false}' | base64 -w0)"
"${adb[@]}" shell "run-as $APP sh -c 'mkdir -p files && echo $payload | base64 -d > $EDITOR_SETTINGS_STORE'"
seed_file "$ROOT/.maestro/fixtures/notes.py" a.py
seed_file "$ROOT/.maestro/fixtures/checkpoint-other.py" b.py
seed_file "$ROOT/.maestro/fixtures/file-editor.py" c.py
rotate_to 1

run_flow "$ROOT/.maestro/tab-close-siblings-dirty.yaml" "$EVIDENCE"
on_disk="$("${adb[@]}" shell "run-as $APP cat \"$NOTEBOOK_DIR/b.py\"" | tr -d '\r')"
[ "$on_disk" = "$(cat "$ROOT/.maestro/fixtures/checkpoint-other.py")" ] ||
  fail "expected b.py to hold its seed after Discard, found: $on_disk"
echo "after the flow, b.py on disk is its seed: $on_disk" | tee "$EVIDENCE/disk.txt"
