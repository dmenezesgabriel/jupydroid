#!/usr/bin/env bash
# A venv's own pip installs into the venv with no flag, base's %pip still lands in the
# Space's user base, and uv's two routes into a Space - apk and pip - measured under proot.
#
#   scripts/python-environments-in-a-space-venv-pip-and-uv-driver.sh
#
# TABLET ONLY (SM-X216B): a cell runs, and on x86_64 the app falls back to FakeKernelGateway.
# Needs the tablet online: pip, apk and uv all download.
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
# shellcheck source=scripts/device-state.sh
. "$ROOT/scripts/device-state.sh"

MODEL="$("$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B|SM-X216B) ;;
  *) echo "refused: this driver must run on the tablet (SM-X216B); this is '$MODEL'"; exit 1 ;;
esac

EVIDENCE="${EVIDENCE_ROOT:-$ROOT/evidence/python-environments-in-a-space/venv-pip-and-uv}"
FLOWS="$ROOT/.maestro/python-environments-in-a-space"
CAPTURES="$EVIDENCE/captures.txt"
THESIS="files/spaces/space-1"
THESIS_HOME="$THESIS/home/jupydroid"
mkdir -p "$EVIDENCE"


# The answer a terminal command wrote, once its last marker is there.
answer() { # answer <file> <last-marker>
  NOTEBOOK_DIR="$THESIS_HOME" wait_for_workspace_text "$1" "$2" 600
  capture "$CAPTURES" "$1, as the terminal wrote it" "$ADB" shell "run-as $APP cat $THESIS_HOME/$1"
}

require_installed_app
"$ADB" shell am force-stop "$APP"
"$ADB" shell "run-as $APP sh -c 'rm -rf files/spaces/space-* files/spaces/base/config.json'"
reset_notebooks
: >"$CAPTURES"

run_part "$FLOWS-create-thesis.yaml" part1-create-thesis
NOTEBOOK_DIR="$THESIS_HOME" seed_notebook "$ROOT/.maestro/fixtures/python-environments-in-a-space-pip.ipynb" "Pip"

run_part "$FLOWS-base-pip-cell.yaml" part2-base-pip-cell
capture "$CAPTURES" "Thesis's usr/pip.conf, written at its start" in_thesis 'cat usr/pip.conf'
capture "$CAPTURES" "where %pip put tabulate: the user base, not the system site-packages" \
  in_thesis 'ls -d pkgs/lib/python3.12/site-packages/tabulate usr/lib/python3.12/site-packages/tabulate 2>&1'
[ -n "$(in_thesis 'ls -d pkgs/lib/python3.12/site-packages/tabulate 2>/dev/null')" ] ||
  { echo "%pip did not land tabulate in Thesis's pkgs/" >&2; exit 1; }

run_part "$FLOWS-venv-pip.yaml" part3-venv-pip
answer venv-pip.txt version-rc=
expect_line venv-pip.txt install-rc=0
expect_line venv-pip.txt version-rc=0
expect_line venv-pip.txt "from /home/jupydroid/envs/stats/lib/python3.12/site-packages/pip"
capture "$CAPTURES" "six is in the venv alone" \
  in_thesis 'ls -d home/jupydroid/envs/stats/lib/python3.12/site-packages/six.py pkgs/lib/python3.12/site-packages/six.py usr/lib/python3.12/site-packages/six.py 2>&1'

run_flow "$FLOWS-venv-pip-missing-package.yaml" "$EVIDENCE/part4-missing-package" || exit 1
answer missing.txt missing-rc=
expect_line missing.txt missing-rc=1
expect_line missing.txt no-such-package

# uv is measured, not required: each route's status is captured whatever it is.
run_part "$FLOWS-uv-from-apk.yaml" part5-uv-from-apk
answer uv-apk.txt uv-rc=
run_part "$FLOWS-uv-from-pip.yaml" part6-uv-from-pip
answer uv-pip.txt uv-rc=
run_part "$FLOWS-uv-venv.yaml" part7-uv-venv
answer uv-venv.txt install-rc=
expect_line uv-venv.txt venv-rc=0
expect_line uv-venv.txt install-rc=0
run_part "$FLOWS-static-uv-install.yaml" part8-static-uv-install
answer uv-static.txt install-rc=
run_part "$FLOWS-static-uv-shown.yaml" part9-static-uv-shown
echo "a venv's plain pip installed into the venv, base's %pip landed in pkgs/, Alpine's uv made and filled a venv; both uv routes are in $CAPTURES"
