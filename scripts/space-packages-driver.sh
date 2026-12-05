#!/usr/bin/env bash
# A Space's terminal installs a package for the Space's kernel - typed as a person types it.
#
#   scripts/space-packages-driver.sh
#
# The flow proves the user-visible half: `jupydroid-env pip install tabulate` in the terminal, then
# a kernel cell resolving `tabulate` out of the kernel's own user base. What this driver adds is
# where it *landed*: rc=0 in the marker file, "Successfully installed" in the log, the package
# under pkgs-gnu/, and neither the musl user base nor the system site-packages touched.
#
# TABLET ONLY: the x86_64 emulator runs no Space, so there is no pip and the kernel cell would
# be the FakeKernelGateway echoing the source.
#
# Needs the tablet online - the same constraint any `pip install` carries.

set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"   # maestro is a JVM tool and needs JAVA_HOME too
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

# EVIDENCE_ROOT lets a later step re-run this gate under its own name, as space-python-driver.sh allows.
EVIDENCE="${EVIDENCE_ROOT:-$ROOT/evidence/space-packages}"
mkdir -p "$EVIDENCE"

mapfile -t DEVICE_ADB < <(device_adb)

require_installed_app

reset_notebooks
seed_notebook "$ROOT/.maestro/fixtures/space-packages.ipynb" "Cold Path"

# A previous run's install must not make this one's "Requirement already satisfied" pass as a
# fresh landing - the assertion is where it lands, so it has to land. Both user bases go: a
# tabulate an earlier bare-`pip` run left in pkgs/ would otherwise sit there while the new install
# lands in pkgs-gnu/, and the musl-base check below would pass on a stale directory.
"${DEVICE_ADB[@]}" shell "run-as $APP rm -rf files/spaces/base/pkgs files/spaces/base/pkgs-gnu files/spaces/base/home/jupydroid/pip-install.log files/spaces/base/home/jupydroid/pip-install.rc" || true

run_flow "$ROOT/.maestro/space-packages.yaml" "$EVIDENCE"

# The marker file is what the flow waited on; its contents are the rc pip exited with.
wait_for_workspace_text "pip-install.rc" "rc=0" 30
wait_for_workspace_text "pip-install.log" "Successfully installed tabulate" 10

# Where it landed: the kernel's user base, and only there. The system site-packages' top level is
# searched at maxdepth 1 because jedi ships typeshed *stubs* for tabulate deeper down - a stub is
# not an install.
"${DEVICE_ADB[@]}" shell "run-as $APP test -d files/spaces/base/pkgs-gnu/lib/python3.12/site-packages/tabulate" ||
  { echo "tabulate is not under pkgs-gnu/, the kernel's user base" >&2; exit 1; }
echo "tabulate landed in files/spaces/base/pkgs-gnu/"

musl=$("${DEVICE_ADB[@]}" shell "run-as $APP find files/spaces/base/pkgs -maxdepth 5 -name 'tabulate*'" | tr -d '\r')
[ -z "$musl" ] || { echo "the install reached the musl user base: $musl" >&2; exit 1; }
echo "files/spaces/base/pkgs/ untouched"

leftovers=$("${DEVICE_ADB[@]}" shell "run-as $APP find files/spaces/base/usr/lib/python3.12/site-packages -maxdepth 1 -name 'tabulate*'" | tr -d '\r')
[ -z "$leftovers" ] || { echo "the system site-packages picked up the install: $leftovers" >&2; exit 1; }
echo "usr/lib/python3.12/site-packages untouched at its top level"
