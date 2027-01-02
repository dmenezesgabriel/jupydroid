#!/usr/bin/env bash
# **A declined `pip uninstall` is not asked again for the kernel.** The bare-pip notice completes for
# the kernel only what the terminal's Python could not do; a person answering `n` to pip's own prompt
# removed nothing, and pip reports the package as installed, so the completion must stay silent.
# The absent case is the positive control: a package the terminal's Python never had is still
# completed for the notebook's kernel.
#
#   nice -n 10 timeout 2400 scripts/pip-uninstall-decline-driver.sh
#
# The terminal draws to a Canvas, so each step keeps a frame; its stderr is redirected to a file the
# driver greps, which is where the completion's two lines would land (`[ -t 1 ]` gates on stdout
# only, and pip's prompt still reaches the tty).
#
# TABLET ONLY (SM-X216B): the terminal, the two interpreters and their user bases exist only under
# the arm64 rootfs.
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

EVIDENCE="${EVIDENCE_ROOT:-$ROOT/evidence/pip-uninstall-decline}"
APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
ASSET="$ROOT/app/src/main/assets/space-tools/pip-hint.sh"

mapfile -t DEVICE_ADB < <(device_adb)

frame() { # frame <label>
  local label="$1"
  "${DEVICE_ADB[@]}" exec-out screencap -p >"$EVIDENCE/$label.png"
  "${DEVICE_ADB[@]}" shell uiautomator dump /sdcard/pip-decline.xml >/dev/null 2>&1 || true
  "${DEVICE_ADB[@]}" pull /sdcard/pip-decline.xml "$EVIDENCE/$label.xml" >/dev/null 2>&1 || true
  "${DEVICE_ADB[@]}" shell rm -f /sdcard/pip-decline.xml >/dev/null 2>&1 || true
}

run_typed() { # run_typed <name> <command>
  local name="$1" command="$2"
  run_flow "$ROOT/.maestro/terminal-command.yaml" "$EVIDENCE/$name" -e "COMMAND=$command" ||
    fail "typing '$name' failed"
}

MODEL="$("${DEVICE_ADB[@]}" shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B | SM-X216B) ;;
  *) fail "refused: this driver must run on the tablet (SM-X216B); this is '$MODEL'" ;;
esac
[ -f "$APK" ] || fail "no APK at $APK: build it with ./gradlew :app:assembleDebug"
# The notice is an asset: an APK older than it proves the wrong build, as it did once before.
[ "$APK" -nt "$ASSET" ] || fail "$APK is older than $ASSET - run ./gradlew :app:assembleDebug first"

mkdir -p "$EVIDENCE"
"${DEVICE_ADB[@]}" shell am force-stop "$APP"
"${DEVICE_ADB[@]}" install --no-incremental -r "$APK" >"$EVIDENCE/install.txt" 2>&1 || fail "the install failed"

run_flow "$ROOT/.maestro/link2symlink-open.yaml" "$EVIDENCE/open" || fail "base never reached a terminal"
frame 00-terminal

# The package is one the terminal's Python has; `n` declines pip's own prompt. stderr goes to a
# file, so a completion that ran is readable beside the frame.
# shellcheck disable=SC2016 # the Space's shell, not this driver, expands these
run_typed decline-typed \
  'pip uninstall tabulate 2>"$HOME/00-decline.err"; echo "decline-rc=$?" >"$HOME/00-decline-rc.txt"; echo done >"$HOME/00-decline-done.txt"'
run_typed decline-answer 'n'
wait_for_workspace_text "00-decline-done.txt" "done" 300 || fail "the declined uninstall never returned"
frame 01-declined
in_app "cat \"$NOTEBOOK_DIR/00-decline.err\"" >"$EVIDENCE/decline.err" 2>&1 || true
in_app "cat \"$NOTEBOOK_DIR/00-decline-rc.txt\"" >"$EVIDENCE/decline-rc.txt" 2>&1 || true

grep -qF "decline-rc=0" "$EVIDENCE/decline-rc.txt" || fail "the declined uninstall did not end 0: $(cat "$EVIDENCE/decline-rc.txt")"
if grep -qF "Uninstalling it from the notebook's kernel instead." "$EVIDENCE/decline.err"; then
  fail "a declined uninstall was completed for the kernel: $(cat "$EVIDENCE/decline.err")"
fi

# The positive control: a package the terminal's Python never had is completed for the kernel.
# shellcheck disable=SC2016 # the Space's shell, not this driver, expands these
run_typed absent \
  'pip uninstall streamlitzzz 2>"$HOME/00-absent.err"; echo "absent-rc=$?" >"$HOME/00-absent-rc.txt"; echo done >"$HOME/00-absent-done.txt"'
wait_for_workspace_text "00-absent-done.txt" "done" 600 || fail "the absent uninstall never returned"
frame 02-absent
in_app "cat \"$NOTEBOOK_DIR/00-absent.err\"" >"$EVIDENCE/absent.err" 2>&1 || true
grep -qF "Uninstalling it from the notebook's kernel instead." "$EVIDENCE/absent.err" ||
  fail "an uninstall of a package the terminal never had was not completed: $(cat "$EVIDENCE/absent.err")"

echo "a declined uninstall of a package the terminal has asked the kernel nothing; an uninstall of"
echo "one it never had was completed for the kernel; frames and stderr are in $EVIDENCE"
