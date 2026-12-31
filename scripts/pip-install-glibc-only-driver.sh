#!/usr/bin/env bash
# A terminal install of a package the terminal's Python cannot have succeeds for the notebook's
# kernel - typed as a person types it, after the report that `pip install streamlit` backtracks to
# 0.8.2 and ends in ResolutionImpossible.
#
#   nice -n 10 timeout 5400 scripts/pip-install-glibc-only-driver.sh
#
# What it asserts, in order: the terminal's pip reads the app's wheels-only environment
# (PIP_ONLY_BINARY=:all:) and is the musl interpreter; `pip install streamlit` ends rc=0 and lands
# in the kernel's user base and only there; a cell imports it and prints the gnu interpreter; the
# same cell answers again after a kill and relaunch, the install being on disk; a bare
# `pip uninstall streamlit` removes it from the kernel and the cell fails again; and a bare
# `pip install tabulate` still lands in the terminal's Python - a successful install is not moved.
#
# TABLET ONLY (SM-X216B): the terminal, the kernel and the two user bases exist only under the
# arm64 rootfs, and every install downloads from PyPI.
# NOT A SUITE FLOW: it starts from a fresh install and wipes the app's data.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
# shellcheck source=scripts/device-reads.sh
. "$ROOT/scripts/device-reads.sh"
# shellcheck source=scripts/reporting-helpers.sh
. "$ROOT/scripts/reporting-helpers.sh"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

EVIDENCE="${EVIDENCE_ROOT:-$ROOT/evidence/pip-install-glibc-only}"
FLOWS="$ROOT/.maestro"

mapfile -t DEVICE_ADB < <(device_adb)

# The frames are looked at by a person, so each one is saved beside the dump of the same moment:
# the dump says what the tree held, the PNG says what the screen drew (the terminal canvas's text
# column reads "" in a dump - `architecture/cross-cutting.md` §8.6).
frame() { # frame <label>
  local label="$1"
  "${DEVICE_ADB[@]}" exec-out screencap -p >"$EVIDENCE/$label.png"
  "${DEVICE_ADB[@]}" shell uiautomator dump /sdcard/pip-glibc.xml >/dev/null 2>&1 || true
  "${DEVICE_ADB[@]}" pull /sdcard/pip-glibc.xml "$EVIDENCE/$label.xml" >/dev/null 2>&1 || true
  "${DEVICE_ADB[@]}" shell rm -f /sdcard/pip-glibc.xml >/dev/null 2>&1 || true
}

seed_streamlit() { seed_notebook "$ROOT/.maestro/fixtures/streamlit-import.ipynb" "Streamlit"; }
seed_tabulate() { seed_notebook "$ROOT/.maestro/fixtures/tabulate-import.ipynb" "Tabulate"; }

kernel_packages="files/spaces/base/pkgs-gnu/lib/python3.12/site-packages"
terminal_packages="files/spaces/base/pkgs/lib/python3.12/site-packages"

MODEL="$("${DEVICE_ADB[@]}" shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B | SM-X216B) ;;
  *) fail "refused: this driver must run on the tablet (SM-X216B); this is '$MODEL'" ;;
esac

# fresh_install installs app-debug.apk, and nothing in the build makes it newer than the asset it
# must carry: a green run against an APK built before the fix proves the wrong build (it did once).
asset="$ROOT/app/src/main/assets/space-tools/pip-hint.sh"
apk="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
[ "$apk" -nt "$asset" ] ||
  fail "$apk is older than $asset - run ./gradlew :app:assembleDebug first"

mkdir -p "$EVIDENCE"
# A cold install: the Space is extracted by this build, so the behaviour is proved on a Space this
# APK prepared, not one an earlier APK left behind.
fresh_install "$EVIDENCE/00-cold-install"
reset_notebooks
seed_streamlit
seed_tabulate

run_flow "$FLOWS/pip-install-glibc-only-part0-the-lines.yaml" "$EVIDENCE/00-the-lines" ||
  fail "the small-package flow failed"
wait_for_workspace_text "watchdog-install.rc" "rc=0" 600 ||
  fail "pip install watchdog did not end rc=0 in the terminal"
frame 00-the-completion-lines

run_flow "$FLOWS/pip-install-glibc-only-part1-config-and-install.yaml" "$EVIDENCE/01-config-and-install" ||
  fail "the terminal flow failed"
wait_for_workspace_text "streamlit-install.rc" "rc=0" 2400 ||
  fail "pip install streamlit did not end rc=0 in the terminal"
frame 01-streamlit-installed

in_app "cat \"$NOTEBOOK_DIR/pip-config.txt\"" >"$EVIDENCE/pip-config.txt"
grep -qF "PIP_ONLY_BINARY" "$EVIDENCE/pip-config.txt" ||
  fail "the terminal's pip is not the wheels-only one the app exports: see pip-config.txt"
grep -qF ":all:" "$EVIDENCE/pip-config.txt" ||
  fail "the terminal's pip is not wheels-only: see pip-config.txt"
grep -qF "linux-aarch64" "$EVIDENCE/pip-config.txt" ||
  fail "the terminal's platform did not read as aarch64: see pip-config.txt"

"${DEVICE_ADB[@]}" shell "run-as $APP test -d $kernel_packages/streamlit" ||
  fail "streamlit is not in the kernel's user base ($kernel_packages)"
streamlit_in_terminal=$("${DEVICE_ADB[@]}" shell "run-as $APP find $terminal_packages -maxdepth 1 -name 'streamlit*'" |
  tr -d '\r')
[ -z "$streamlit_in_terminal" ] ||
  fail "the completed install also reached the terminal's user base: $streamlit_in_terminal"
echo "streamlit landed in $kernel_packages and not in $terminal_packages"

seed_streamlit
run_flow "$FLOWS/pip-install-glibc-only-part2-import.yaml" "$EVIDENCE/02-cell-imports" ||
  fail "the cell did not import the package the terminal installed"
frame 02-cell-imports

# The install is on the Space's disk, not in the session that ran it.
"${DEVICE_ADB[@]}" shell am force-stop "$APP"
seed_streamlit
run_flow "$FLOWS/pip-install-glibc-only-part2-import.yaml" "$EVIDENCE/03-after-relaunch" ||
  fail "the cell did not import the package after a kill and relaunch"
frame 03-after-relaunch

run_flow "$FLOWS/pip-install-glibc-only-part3-uninstall-and-tabulate.yaml" \
  "$EVIDENCE/04-uninstall-and-tabulate" || fail "the uninstall/tabulate flow failed"
wait_for_workspace_text "streamlit-uninstall.rc" "rc=0" 300 ||
  fail "pip uninstall streamlit did not end rc=0 in the terminal"
wait_for_workspace_text "tabulate-install.rc" "rc=0" 300 ||
  fail "pip install tabulate did not end rc=0 in the terminal"
frame 04-uninstall-and-tabulate

"${DEVICE_ADB[@]}" shell "run-as $APP test ! -d $kernel_packages/streamlit" ||
  fail "streamlit is still in the kernel's user base after the uninstall"
"${DEVICE_ADB[@]}" shell "run-as $APP test -d $terminal_packages/tabulate" ||
  fail "tabulate is not in the terminal's user base: a successful bare install moved"
"${DEVICE_ADB[@]}" shell "run-as $APP test ! -d $kernel_packages/tabulate" ||
  fail "tabulate also reached the kernel's user base: a successful bare install was moved"
echo "the uninstall left the kernel, and tabulate stayed where bare pip put it"

seed_streamlit
run_flow "$FLOWS/pip-install-glibc-only-part4-import-after-uninstall.yaml" \
  "$EVIDENCE/05-cell-after-uninstall" || fail "the cell still imported the uninstalled package"
frame 05-cell-after-uninstall

seed_tabulate
run_flow "$FLOWS/pip-install-glibc-only-part5-import-tabulate.yaml" "$EVIDENCE/06-tabulate-stays-the-terminals" ||
  fail "the kernel imported a package only the terminal's Python has"
frame 06-tabulate-stays-the-terminals

echo "the terminal completed a glibc-only install for the kernel, removed it, and left a musl"
echo "package where bare pip puts it; frames and dumps are in $EVIDENCE"
