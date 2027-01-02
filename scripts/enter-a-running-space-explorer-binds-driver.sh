#!/usr/bin/env bash
# The explorer, Recents and the notebook repository bind to the entered Space - Thesis
# lists and writes its own `home/jupydroid`, and base afterwards lists its own and none of Thesis's.
#
#   scripts/enter-a-running-space-explorer-binds-driver.sh
#
# TABLET ONLY (SM-X216B): creating a Space copies the bundled rootfs, which only arm64 ships - on
# x86_64 the create is refused and there is no second Space to enter.
#
# NOT A SUITE FLOW: it removes every user Space on the device.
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

MODEL="$("$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B|SM-X216B) ;;
  *) echo "refused: this driver must run on the tablet (SM-X216B); this is '$MODEL'"; exit 1 ;;
esac

EVIDENCE="${EVIDENCE_ROOT:-$ROOT/evidence/enter-a-running-space/files-bind}"
FLOWS="$ROOT/.maestro/enter-a-running-space"
CAPTURES="$EVIDENCE/run-as.txt"
mkdir -p "$EVIDENCE"


listing() { "$ADB" shell "run-as $APP ls -1 files/spaces/$1/home/jupydroid" | tr -d '\r'; }

recents() { "$ADB" shell "run-as $APP cat files/recent-documents.json" | tr -d '\r'; }

expect_listed() { # expect_listed <space-id> <name> <yes|no>
  local found=no
  listing "$1" | grep -qx -- "$2" && found=yes
  [ "$found" = "$3" ] || { echo "expected '$2' listed under $1: $3, was $found" >&2; exit 1; }
}

require_installed_app
"$ADB" shell am force-stop "$APP"
"$ADB" shell "run-as $APP sh -c 'rm -rf files/spaces/space-*'"
reset_notebooks
seed_notebook "$ROOT/.maestro/fixtures/real-kernel.ipynb" "Real Kernel"
: >"$CAPTURES"

run_part "$FLOWS-files-bind.yaml" part1-files-bind
capture "$CAPTURES" "space-1's home/jupydroid" listing space-1
capture "$CAPTURES" "base's home/jupydroid" listing base
capture "$CAPTURES" "files/recent-documents.json" recents
expect_listed space-1 Untitled.ipynb yes
expect_listed base Untitled.ipynb no
expect_listed base "Real Kernel.ipynb" yes
recents | grep -q '"path":"Untitled.ipynb","directory":false,"space":"space-1"' ||
  { echo "expected Untitled.ipynb tagged space-1 in recents" >&2; exit 1; }

echo "Thesis listed and wrote its own workspace, its recent was tagged space-1, and base listed only its own"
