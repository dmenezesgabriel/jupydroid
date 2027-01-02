#!/usr/bin/env bash
# The demo and its measurements: on a notebook whose kernel is a project venv, the report's
# `%pip` cell and the imports after it are not flagged as errors, pyflakes' finished-unused warning
# still is, and completion resolves the venv's package.
#
# The APK is installed over the one on the tablet (data kept), the fixture is seeded, and steps run
# as separate flows so a UI dump can be taken at each screen change:
# open, warm-up run (kernel session), the magic cell, the imports, and the completion ask.
#
#   nice -n 10 timeout 2400 scripts/notebook-language-server-driver.sh
#
# TABLET ONLY (SM-X216B): the notebook's kernel is the gnu payload's venv interpreter and every cell
# runs on it; on x86_64 no kernel session opens and no document is synced.
#
# EVIDENCE is local and never committed (ADR-0132). The dumps are the oracle for the marks: a
# gutter mark states its own diagnostics for TalkBack (`diagnosticSummary`), which is what a flow
# and a dump can read where a squiggle's pixels cannot.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/reporting-helpers.sh
. "$ROOT/scripts/reporting-helpers.sh"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

EVIDENCE="${EVIDENCE_ROOT:-$ROOT/evidence/jd-156}"
FLOWS="$ROOT/.maestro"
APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
FIXTURE="$ROOT/.maestro/fixtures/0-lsp-magics.ipynb"


MODEL="$("$ADB" shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B|SM-X216B) ;;
  *) fail "refused: this driver must run on the tablet (SM-X216B); this is '$MODEL'" ;;
esac
[ -f "$APK" ] || fail "no APK at $APK: build it with ./gradlew :app:assembleDebug"

require_installed_app
mkdir -p "$EVIDENCE"

"$ADB" shell am force-stop "$APP"
"$ADB" install --no-incremental -r "$APK" 2>&1 | tr -d '\r' >"$EVIDENCE/install.txt"
# The demo starts from a workspace it seeded: leftover notebooks from earlier runs would otherwise
# decide which rows the browser shows, and the environment this notebook needs is made by the flow
# below rather than found on the device.
reset_notebooks
seed_file "$FIXTURE" "0-lsp-magics.ipynb"

dump() { # dump <step>
  local step="$1"
  "$ADB" shell uiautomator dump /sdcard/jd156.xml >/dev/null 2>&1 || true
  "$ADB" pull /sdcard/jd156.xml "$EVIDENCE/hierarchy-$step.xml" >/dev/null 2>&1 || true
  "$ADB" shell rm -f /sdcard/jd156.xml >/dev/null 2>&1 || true
  # Every mark the screen states, one per line, so the evidence says what a person would be told.
  grep -o 'diagnostic on line [^"]*' "$EVIDENCE/hierarchy-$step.xml" 2>/dev/null |
    sed 's/&quot;/"/g' >"$EVIDENCE/marks-$step.txt" || true
}

step() { # step <name> <flow>
  local name="$1" flow="$2"
  run_flow "$FLOWS/$flow.yaml" "$EVIDENCE/$name" || fail "$name failed"
  dump "$name"
  cat "$EVIDENCE/marks-$name.txt" 2>/dev/null || true
}

run_flow "$FLOWS/lsp-notebook-create-env.yaml" "$EVIDENCE/create-env" || fail "the environment creation failed"
dump create-env
wait_for_workspace_text 00-create-done.txt "done" 600 ||
  fail "jupydroid-env create did not finish"
"$ADB" shell "run-as $APP grep -qF 'create-rc=0' \"$NOTEBOOK_DIR/10-create.txt\"" ||
  fail "jupydroid-env create exited nonzero: $("$ADB" shell "run-as $APP cat \"$NOTEBOOK_DIR/10-create.txt\"")"

step open lsp-notebook-open
step run-all lsp-notebook-run-all
# The first publish follows the server's lazy spawn; the dump is taken once it has landed.
sleep 25
dump run-all-marks
step unused lsp-notebook-unused
step completion lsp-notebook-completion

# The marks are read from the frames (a person's view) and from the port itself in
# `StdioLanguageServerDeviceTest`: the gutter's TalkBack text is not in a `uiautomator` dump, so a
# grep here would pass against a screen full of squiggles.

echo "the notebook drew the marks above on a venv kernel; the completion ask is in the next step"
