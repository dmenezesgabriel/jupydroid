#!/usr/bin/env bash
# A terminal shell is installed from a stopped Space's Settings: a cold install opens Base's
# Settings on the Shells rows - sh already "Installed", zsh "Not installed" - the zsh row expands
# to the exact script bytes before Install runs them, the run's output streams into the row, the
# Shell field gains zsh once the probe finds it on the disk, and after a kill and relaunch the
# row still reports installed, the field still reads zsh, and a new terminal still opens it -
# `echo $SHELL` answering /bin/zsh through run-as, since the terminal's Canvas is no assertion's
# business (architecture/cross-cutting.md §8.6).
#
#   ANDROID_SERIAL=TABLET_SERIAL scripts/shell-install-driver.sh [evidence subdirectory, run by default]
#
# TABLET ONLY (SM-X216B): the probe, the install and the terminals exec inside the Space's real
# proot shell, which only arm64 ships a rootfs for. The demo runs at one pane (portrait) - the
# same width the harness install suite drives.
#
# The autosuggestion is asserted by what it ran, not by what the frame suggests it drew: the
# seeded `echo ghost > zsh-suggested.txt` is removed, `echo gh` typed, Ctrl+E accepts the whole
# suggestion, and only the full accepted line - never the six typed chars - could write `ghost`
# back into the file.
# NOT A SUITE FLOW: it starts from a fresh install and wipes the app's data.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/reporting-helpers.sh
. "$ROOT/scripts/reporting-helpers.sh"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"
# shellcheck source=scripts/rotation-reads.sh
. "$ROOT/scripts/rotation-reads.sh"

MODEL="$("$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B|SM-X216B) ;;
  *) echo "refused: this driver must run on the tablet (SM-X216B); this is '$MODEL'"; exit 1 ;;
esac

EVIDENCE="$ROOT/evidence/shell-install/${1:-run}"
FLOWS="$ROOT/.maestro/shell-install"


trap restore_rotation EXIT

mkdir -p "$EVIDENCE"
fresh_install "$EVIDENCE/install"
reset_notebooks
rotate_to 0

run_flow "$FLOWS-part1-install.yaml" "$EVIDENCE/installs" || fail "part 1 failed"
run_flow "$FLOWS-part2-terminal.yaml" "$EVIDENCE/terminal" || fail "part 2 failed"
run_flow "$FLOWS-part3-relaunched.yaml" "$EVIDENCE/relaunched" || fail "part 3 failed"

# What the Space's disk holds after the demo, read back through run-as: the apk'd binary, the rc
# the install wrote, and the three files the typed commands wrote - recorded before the asserts
# so a failure still leaves the full disk read.
{
  echo "# run-as reads of files/spaces/base after the demo"
  echo "== bin/zsh =="
  "${adb[@]}" shell "run-as $APP ls -l files/spaces/base/bin/zsh" || echo "ABSENT"
  echo "== home/jupydroid/.zshrc =="
  "${adb[@]}" shell "run-as $APP cat \"$NOTEBOOK_DIR/.zshrc\"" || echo "ABSENT"
  for file in zsh-shell.txt zsh-suggested.txt zsh-relaunch.txt; do
    echo "== $file =="
    "${adb[@]}" shell "run-as $APP cat \"$NOTEBOOK_DIR/$file\"" || echo "ABSENT"
  done
} >"$EVIDENCE/captures.txt"
cat "$EVIDENCE/captures.txt"

# The assertions the demo exists for: each file's contents are what only the real shell could
# have written - the picked shell's env var, the accepted suggestion's whole line, and the same
# answer after a kill and a fresh start.
wait_for_workspace_text zsh-shell.txt "/bin/zsh" 30 ||
  fail "zsh-shell.txt does not hold /bin/zsh - the new terminal did not open the picked shell"
wait_for_workspace_text zsh-suggested.txt "ghost" 30 ||
  fail "zsh-suggested.txt does not hold ghost - the accepted autosuggestion never ran"
wait_for_workspace_text zsh-relaunch.txt "/bin/zsh" 30 ||
  fail "zsh-relaunch.txt does not hold /bin/zsh - the pick did not survive the relaunch"
"${adb[@]}" shell "run-as $APP test -x files/spaces/base/bin/zsh" ||
  fail "bin/zsh absent on the Space's disk - the install did not land"
"${adb[@]}" shell "run-as $APP grep -q zsh-autosuggestions \"$NOTEBOOK_DIR/.zshrc\"" ||
  fail ".zshrc absent or without the plugin's source line - the install's rc did not land"
