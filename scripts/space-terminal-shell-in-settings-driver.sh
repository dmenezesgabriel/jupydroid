#!/usr/bin/env bash
# A stopped Space's Settings offers the terminal-shell pick: the field carrying the probe's own
# answer, and - opened - the installed-only menu the launch resolves against. No pick is changed;
# the install demo is its own flow.
#
#   scripts/space-terminal-shell-in-settings-driver.sh
#
# TABLET ONLY (SM-X216B): the probe runs each shell's `command -v` through the Space's real proot
# shell, which only arm64 ships a rootfs for.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

MODEL="$("$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B|SM-X216B) ;;
  *) echo "refused: this driver must run on the tablet (SM-X216B); this is '$MODEL'"; exit 1 ;;
esac

EVIDENCE="${EVIDENCE_ROOT:-$ROOT/evidence/space-terminal-shell-in-settings}"
mkdir -p "$EVIDENCE"

require_installed_app
run_flow "$ROOT/.maestro/space-terminal-shell-in-settings.yaml" "$EVIDENCE"
