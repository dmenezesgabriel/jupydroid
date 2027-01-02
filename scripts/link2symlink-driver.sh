#!/usr/bin/env bash
# The demo of a Space's faked hard links: a link is one entry in the guest's listing, a tree that
# holds one copies with `cp -al`, 1100 files named __init__.py link without running out of slots,
# and the tree still resolves after the app is killed and relaunched. The frames are the evidence
# (the terminal draws to a Canvas); each command also writes what it saw, and the driver reads the
# files back beside them.
#
#   nice -n 10 timeout 2400 scripts/link2symlink-driver.sh
#
# Needs an APK built with `:app:assembleDebug`. Upgrades in place, so the app's data survives.
#
# TABLET ONLY (SM-X216B): the links are the Space's proot's.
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

EVIDENCE="$ROOT/evidence/proot-l2s"
APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
OPEN="$ROOT/.maestro/link2symlink-open.yaml"
COMMAND_FLOW="$ROOT/.maestro/terminal-command.yaml"

MODEL="$("$ADB" shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B | SM-X216B) ;;
  *) fail "refused: this driver must run on the tablet (SM-X216B); this is '$MODEL'" ;;
esac
[ -f "$APK" ] || fail "no APK at $APK: build it with ./gradlew :app:assembleDebug"

require_installed_app
mkdir -p "$EVIDENCE"
mapfile -t DEVICE_ADB < <(device_adb)

read_back() { # read_back <name> - what the command wrote, beside the frame it took
  in_app "cat \"$NOTEBOOK_DIR/00-$1.txt\"" >"$EVIDENCE/00-$1.txt" 2>&1 || true
}

run_command() { # run_command <name> <command>
  local name="$1" command="$2"
  run_flow "$COMMAND_FLOW" "$EVIDENCE/$name" -e "COMMAND=$command" || fail "the '$name' command failed"
  wait_for_workspace_text "00-$name-done.txt" "done" 900 || fail "the '$name' command did not finish"
  "${DEVICE_ADB[@]}" exec-out screencap -p >"$EVIDENCE/$name.png"
  read_back "$name"
}

"${DEVICE_ADB[@]}" shell am force-stop "$APP"
"${DEVICE_ADB[@]}" install --no-incremental -r "$APK" >"$EVIDENCE/install.txt" 2>&1 || fail "the install failed"
reset_notebooks
run_flow "$OPEN" "$EVIDENCE/open" || fail "the app never reached a terminal"

# One line each: Maestro types the command into the terminal's line editor and drops a newline,
# so a multi-line script arrives with its lines run together.
# shellcheck disable=SC2016 # the Space's shell, not this driver, expands these
run_command a 'mkdir -p $HOME/l2s-demo/d; echo hi > $HOME/l2s-demo/d/f; ln $HOME/l2s-demo/d/f $HOME/l2s-demo/d/g; { echo "--- ls -A d"; ls -A $HOME/l2s-demo/d; echo "--- ls -A /"; ls -A /; } 2>&1 | tee "$HOME/00-a.txt"; echo done > "$HOME/00-a-done.txt"'

# shellcheck disable=SC2016 # the Space's shell, not this driver, expands these
run_command b '{ echo "--- cp -al"; cp -al $HOME/l2s-demo/d $HOME/l2s-demo/d2; echo "cp_rc=$?"; echo "--- ls -A d2"; ls -A $HOME/l2s-demo/d2; echo "--- nlink and content"; stat -c "%h" $HOME/l2s-demo/d2/f; cat $HOME/l2s-demo/d2/g; } 2>&1 | tee "$HOME/00-b.txt"; echo done > "$HOME/00-b-done.txt"'

# shellcheck disable=SC2016 # the Space's shell, not this driver, expands these
run_command c 'created=0; for i in $(seq 1 1100); do mkdir -p "$HOME/l2s-demo/n$i"; echo x > "$HOME/l2s-demo/n$i/__init__.py"; ln "$HOME/l2s-demo/n$i/__init__.py" "$HOME/l2s-demo/n$i/linked" && created=$((created + 1)); done; { echo "--- created of 1100"; echo "$created"; echo "--- files behind them"; ls -A /.l2s | wc -l; } 2>&1 | tee "$HOME/00-c.txt"; echo done > "$HOME/00-c-done.txt"'

# Killed, not stopped: what the layout means has to be in the binary and on the disk, not in a
# process that was still warm.  A fresh launch lands on the Spaces home, so the terminal is opened
# again before the last command is typed.
"${DEVICE_ADB[@]}" shell am force-stop "$APP"
run_flow "$OPEN" "$EVIDENCE/relaunch" || fail "the app never reached a terminal after the kill"
# shellcheck disable=SC2016 # the Space's shell, not this driver, expands these
run_command d '{ echo "--- ls -A d"; ls -A $HOME/l2s-demo/d; echo "--- the copy still reads"; cat $HOME/l2s-demo/d2/g; echo "--- its count"; stat -c "%h" $HOME/l2s-demo/d/g; } 2>&1 | tee "$HOME/00-d.txt"; rm -rf "$HOME/l2s-demo"; echo done > "$HOME/00-d-done.txt"'

# The demo's tree goes: a Space's home is the user's, and 1100 directories of evidence are not
# something to leave in it.
in_app "rm -rf \"$NOTEBOOK_DIR/l2s-demo\"" || true

echo "$EVIDENCE"
