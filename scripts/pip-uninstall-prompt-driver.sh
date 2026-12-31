#!/usr/bin/env bash
# The kernel pip's own confirmation is answered as a person meets it: `pip uninstall streamlit` is
# typed without `-y`, the terminal's Python does not have it, and the completion runs
# `jupydroid-env pip uninstall`, which asks `Proceed (Y/n)?` - the prompt `-y` used to skip.
#
# It also puts one package in both user bases and answers `n` to the terminal's prompt, because
# cancelling there leaves the terminal's base unchanged and the completion still offers the
# kernel's uninstall. The commit body records whether that second prompt reads sensibly; the
# driver records what happened rather than deciding it.
#
#   nice -n 10 timeout 5400 scripts/pip-uninstall-prompt-driver.sh
#
# TABLET ONLY (SM-X216B): the terminal, the kernel and the two user bases exist only under the
# arm64 rootfs, and the installs download from PyPI.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/reporting-helpers.sh
. "$ROOT/scripts/reporting-helpers.sh"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

EVIDENCE="${EVIDENCE_ROOT:-$ROOT/evidence/pip-uninstall-prompt}"
FLOWS="$ROOT/.maestro"

mapfile -t DEVICE_ADB < <(device_adb)

in_app() { "${DEVICE_ADB[@]}" shell "run-as $APP sh -c '$1'" | tr -d '\r'; }

# The frame is what a person saw; the dump of the same moment is the tree beside it. The terminal's
# canvas reads "" in a dump (architecture/cross-cutting.md §8.6), so the PNG is the evidence of the
# prompt and the dump proves which screen was up.
frame() {
  local label="$1"
  "${DEVICE_ADB[@]}" exec-out screencap -p >"$EVIDENCE/$label.png"
  "${DEVICE_ADB[@]}" shell uiautomator dump /sdcard/pip-prompt.xml >/dev/null 2>&1 || true
  "${DEVICE_ADB[@]}" pull /sdcard/pip-prompt.xml "$EVIDENCE/$label.xml" >/dev/null 2>&1 || true
  "${DEVICE_ADB[@]}" shell rm -f /sdcard/pip-prompt.xml >/dev/null 2>&1 || true
}

# One line into the terminal on screen, through a real tap and the IME's own text entry.
type_line() {
  run_flow "$FLOWS/terminal-type-line.yaml" "$EVIDENCE/typed" -e "LINE=$1" ||
    fail "could not type: $1"
}

seed_streamlit() { seed_notebook "$ROOT/.maestro/fixtures/streamlit-import.ipynb" "Streamlit"; }

kernel_packages="files/spaces/base/pkgs-gnu/lib/python3.12/site-packages"
terminal_packages="files/spaces/base/pkgs/lib/python3.12/site-packages"

MODEL="$("${DEVICE_ADB[@]}" shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B | SM-X216B) ;;
  *) fail "refused: this driver must run on the tablet (SM-X216B); this is '$MODEL'" ;;
esac

# The prompt is the installed APK's completion, not the working tree's. A build older than the
# asset has proved the wrong thing here once already (scripts/pip-install-glibc-only-driver.sh).
apk="$("${DEVICE_ADB[@]}" shell pm path "$APP" | tr -d '\r' | sed 's/package://' | head -1)"
installed=$("${DEVICE_ADB[@]}" shell "unzip -p '$apk' assets/space-tools/pip-hint.sh" | sha256sum | cut -d' ' -f1)
expected=$(git -C "$ROOT" show HEAD:app/src/main/assets/space-tools/pip-hint.sh | sha256sum | cut -d' ' -f1)
[ "$installed" = "$expected" ] ||
  fail "the installed APK carries pip-hint.sh $installed, not HEAD's $expected - install this build first"

mkdir -p "$EVIDENCE"
reset_notebooks
seed_streamlit

run_flow "$FLOWS/pip-uninstall-prompt-open.yaml" "$EVIDENCE/00-open" ||
  fail "could not open base's terminal"

# The reported command, typed as a person types it (no -y), then a frame of the prompt it draws.
type_line "pip install streamlit; echo rc=\$? > streamlit-install.rc"
wait_for_workspace_text "streamlit-install.rc" "rc=0" 2400 ||
  fail "pip install streamlit did not end rc=0 in the terminal"
frame 01-streamlit-installed
run_flow "$FLOWS/pip-install-glibc-only-part2-import.yaml" "$EVIDENCE/02-cell-imports" ||
  fail "the cell did not import the package the completion installed"
frame 02-cell-imports

type_line "pip uninstall streamlit; echo rc=\$? > streamlit-uninstall-prompt.rc"
# The completion's kernel pip is a second proot and pip, and it walks the package before it asks:
# 5 s framed the two completion lines but not the prompt (measured on SM-X216B). The y is buffered
# by the pty if it is sent before the prompt, so the wait costs nothing but a slower run.
sleep 30
frame 03-kernel-pip-prompt
type_line "y"
wait_for_workspace_text "streamlit-uninstall-prompt.rc" "rc=0" 300 ||
  fail "answering y did not complete the kernel's uninstall (see tabulate-style rc file)"
frame 04-after-yes
run_flow "$FLOWS/pip-install-glibc-only-part4-import-after-uninstall.yaml" "$EVIDENCE/05-cell-fails" ||
  fail "the cell still imported the package the kernel's pip removed"
frame 05-cell-fails

# The `n` case: the package is in both bases, so the terminal's prompt can be declined and the
# completion offers the kernel's uninstall a second time.
type_line "pip install tabulate; echo rc=\$? > tabulate-terminal-install.rc"
wait_for_workspace_text "tabulate-terminal-install.rc" "rc=0" 600 ||
  fail "pip install tabulate did not end rc=0 in the terminal's Python"
type_line "jupydroid-env pip install tabulate; echo rc=\$? > tabulate-kernel-install.rc"
wait_for_workspace_text "tabulate-kernel-install.rc" "rc=0" 600 ||
  fail "jupydroid-env pip install tabulate did not end rc=0"
type_line "pip uninstall tabulate; echo rc=\$? > tabulate-uninstall.rc"
sleep 5
frame 06-terminal-pip-prompt
type_line "n"
sleep 4
frame 07-kernel-pip-prompt
type_line "n"
sleep 2
frame 08-after-no

in_app "cat \"$NOTEBOOK_DIR/tabulate-uninstall.rc\"" >"$EVIDENCE/tabulate-uninstall.rc" || true
in_app "test -d $terminal_packages/tabulate && echo terminal-kept" >"$EVIDENCE/tabulate-in-terminal.txt" || true
in_app "test -d $kernel_packages/tabulate && echo kernel-kept" >"$EVIDENCE/tabulate-in-kernel.txt" || true

echo "frames and dumps are in $EVIDENCE"
echo "the kernel's prompt was answered y; the terminal's n left tabulate in place."
cat "$EVIDENCE/tabulate-uninstall.rc" 2>/dev/null || true
