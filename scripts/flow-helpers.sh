#!/usr/bin/env bash
# Sourced by the drivers. Not executable on its own.
#
# The flow-running helpers every driver shares: running one part of a multi-part demo into its
# evidence directory, running a flow once per system theme, and reporting what a saved notebook
# kept. One copy means one behaviour across the drivers that used to carry their own.
#
#   . "$ROOT/scripts/flow-helpers.sh"
#   run_part "$FLOWS-part2-save.yaml" part2-save
#   run_in_theme dark yes seed_palette
#   saved_run "$THESIS_HOME/Untitled.ipynb"
#
# The caller sources maestro-run.sh first, and sets EVIDENCE, FLOW where run_in_theme is used
# and APP where saved_run is used.

# shellcheck disable=SC2154  # the caller's EVIDENCE, FLOW and APP
# shellcheck source=scripts/device-evidence.sh
. "$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/device-evidence.sh"

run_part() { # run_part <flow file> <evidence subdirectory under $EVIDENCE>
  run_flow "$1" "$EVIDENCE/$2" || exit 1
}

run_part_with_hierarchy() { # ..., then the view tree the flow left
  run_part "$1" "$2"
  dump_hierarchy "$EVIDENCE/$2/hierarchy.xml" || true
}

run_in_theme() { # run_in_theme <theme> <night yes|no> [seed function]
  local theme="$1" night="$2"
  echo "=== $theme (uimode night $night) ==="
  # `cmd uimode night` is the system-wide setting isSystemInDarkTheme() reads. Set before the
  # launch, not after: a mid-flow change recreates the activity and loses the opened notebook.
  adb_shell cmd uimode night "$night"
  reset_notebooks
  if [ "$#" -ge 3 ]; then "$3"; fi
  run_flow "$FLOW" "$EVIDENCE/$theme"
}

# The kernel a notebook recorded, and what its cells printed, as the editor saved them - an
# error output carries no `text`, so `ename: evalue` is printed for it.
saved_run() { # saved_run <notebook path under files/>
  local adb
  mapfile -t adb < <(device_adb)
  "${adb[@]}" exec-out run-as "$APP" cat "$1" | python3 -c '
import json, sys
nb = json.load(sys.stdin)
print("kernelspec:", nb["metadata"]["kernelspec"]["name"])
for c in nb["cells"]:
    for o in c["outputs"]:
        if o.get("output_type") == "error":
            print(o["ename"] + ": " + o["evalue"])
        else:
            print(o.get("data", {}).get("text/plain", "".join(o.get("text", []))))
'
}
