#!/usr/bin/env bash
# The home's Open is enabled only on a running Space and enters that Space, and the shared
# `open-base-space.yaml` runs base before it opens it.
#
#   scripts/enter-a-running-space-open-gated-driver.sh
#
# TABLET ONLY (SM-X216B): Run boots a real jupyter_server and part 2 runs a cell, and only arm64
# ships a rootfs - on x86_64 the home's servers are FakeSpaceServers and nothing would start.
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
# shellcheck source=scripts/server-reads.sh
. "$ROOT/scripts/server-reads.sh"
# shellcheck source=scripts/flow-helpers.sh
. "$ROOT/scripts/flow-helpers.sh"

MODEL="$("$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B|SM-X216B) ;;
  *) echo "refused: this driver must run on the tablet (SM-X216B); this is '$MODEL'"; exit 1 ;;
esac

EVIDENCE="${EVIDENCE_ROOT:-$ROOT/evidence/enter-a-running-space/open-gate}"
FLOWS="$ROOT/.maestro/enter-a-running-space"
CAPTURES="$EVIDENCE/ps.txt"
mkdir -p "$EVIDENCE"

require_installed_app
"$ADB" shell am force-stop "$APP"
"$ADB" shell "run-as $APP sh -c 'rm -rf files/spaces/space-*'"
reset_notebooks
seed_notebook "$ROOT/.maestro/fixtures/real-kernel.ipynb" "Real Kernel"
: >"$CAPTURES"

run_part "$FLOWS-open-gate.yaml" part1-open-gate
capture "$CAPTURES" "after Run Thesis and Open, back on the home" servers
expect_servers space-1 1
expect_servers base 0

run_part "$FLOWS-cold-open-base.yaml" part2-cold-open-base
capture "$CAPTURES" "after a cold open of base and its cell" servers
expect_servers base 1

echo "Open followed each row's Running, Open entered Thesis, and a cold open ran base before entering it"
