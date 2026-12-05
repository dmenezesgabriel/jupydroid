#!/usr/bin/env bash
# A rename from the open notebook's own tab, which moves only `openDocumentPaths` and never the
# back stack. The browser has to carry the row's mark in the same frame as the tab title, with no
# navigation in between - the flow asserts the renamed row is `selected`, then renames it back.
# WIDE WINDOW (>= 840dp): the mark is the row beside the document, so the driver checks its width.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
OUT="${EVIDENCE_ROOT:-$ROOT/evidence/rename-tab-marks-row}"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

WIDTH_DP="$(window_width_dp)"
if [ "$WIDTH_DP" -lt 840 ]; then
  echo "this flow must run on a wide (>= 840dp) window; $WIDTH_DP is not one" >&2
  exit 1
fi

reset_notebooks
seed_notebook "$ROOT/.maestro/fixtures/switch-alpha.ipynb" "Switch Alpha"

run_flow "$ROOT/.maestro/rename-tab-marks-row.yaml" "$OUT"

"$ADB" shell run-as "$APP" "test -e \"$NOTEBOOK_DIR/Switch Alpha.ipynb\"" || {
  echo "the flow did not leave Switch Alpha.ipynb behind; it renames back at its end" >&2
  "$ADB" shell run-as "$APP" ls "$NOTEBOOK_DIR" >&2
  exit 1
}
echo "the workspace is back at Switch Alpha.ipynb"
