#!/usr/bin/env bash
# A cell change ends a history walk: the next tap filters against the cell that has the caret.
#
# TABLET ONLY (SM-X216B). The walk asks a real kernel what it ran, and `alpha + 1` - deleted from
# the notebook before the first key is pressed - is what the second tap must bring back. On the
# x86_64 emulator `MainActivity` falls back to `FakeKernelGateway`, so the flow would be about the
# fake rather than about ipykernel.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"   # maestro is a JVM tool and needs JAVA_HOME too
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

EVIDENCE="$ROOT/evidence/access-kernel-history-across-cells"
mkdir -p "$EVIDENCE"

mapfile -t DEVICE_ADB < <(device_adb)

reset_notebooks
seed_notebook "$ROOT/.maestro/fixtures/access-kernel-history-across-cells.ipynb" "History Across Cells"

# IPython's history is a sqlite database under the kernel's HOME, and `reset_notebooks` does not
# reach it: its `rm -rf ./*` does not match dotfiles, so `.ipython/profile_default/history.sqlite`
# survives every reset and carries entries from previous runs of this and any other flow. Cleared
# for `access-kernel-history-driver.sh`'s reason: the walk below must start from a kernel whose
# whole history is what this run put there.
"${DEVICE_ADB[@]}" shell "run-as $APP rm -rf files/spaces/base/home/jupydroid/.ipython" || true

run_flow "$ROOT/.maestro/access-kernel-history-across-cells.yaml" "$EVIDENCE" || exit 1

# Back to the app's own default, so no flow run after this one on the same device inherits a
# setting nobody chose for it - the same restore `kernel-history-setting` makes, and for its reason.
"${DEVICE_ADB[@]}" shell am force-stop "$APP"
"${DEVICE_ADB[@]}" shell "run-as $APP rm -f files/editor-settings.json"
