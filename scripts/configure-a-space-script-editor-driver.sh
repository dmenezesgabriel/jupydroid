#!/usr/bin/env bash
# A Space's startup script is edited in a code cell's own field - numbered and coloured
# as bash - and stored as typed; a `.sh` file in the file editor takes the same colours.
#
#   scripts/configure-a-space-script-editor-driver.sh
#
# Either device: nothing runs a cell, and the file editor reads the workspace through the adapter
# the device has.
#
# NOT A SUITE FLOW: it removes every user Space on the device, and base's config.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/reporting-helpers.sh
. "$ROOT/scripts/reporting-helpers.sh"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"
# shellcheck source=scripts/flow-helpers.sh
. "$ROOT/scripts/flow-helpers.sh"

EVIDENCE="${EVIDENCE_ROOT:-$ROOT/evidence/configure-a-space/script-editor}"
FLOWS="$ROOT/.maestro/configure-a-space"
CAPTURES="$EVIDENCE/captures.txt"
mkdir -p "$EVIDENCE"


base_config() { "$ADB" shell run-as "$APP" cat files/spaces/base/config.json; }

require_installed_app
"$ADB" shell am force-stop "$APP"
"$ADB" shell "run-as $APP sh -c 'rm -rf files/spaces/space-* files/spaces/base/config.json'"
reset_notebooks
: >"$CAPTURES"

run_part "$FLOWS-script-editor.yaml" part1-script-editor
capture "$CAPTURES" "base's config.json after the save" base_config
# shellcheck disable=SC2016 # the single quotes hold Python source, not shell
base_config | python3 -c '
import json, sys
script = json.load(sys.stdin)["settings"]["startupScript"]
assert script == "# prepare\nexport DATA=$HOME/data\necho \"ready $DATA\"", repr(script)
' || { echo "base's stored script is not the three lines typed" >&2; exit 1; }

# The script would run on base's start; this part is about the file editor, so it goes.
"$ADB" shell "run-as $APP rm -f files/spaces/base/config.json"
seed_file "$ROOT/.maestro/fixtures/configure-a-space-setup.sh" "setup.sh"
run_part "$FLOWS-shell-file.yaml" part2-shell-file
echo "base's startup script was typed into a numbered, bash-coloured field and stored verbatim; setup.sh opened coloured the same"
