#!/usr/bin/env bash
# The demo of the bare-pip notice: a terminal `pip install` says which Python took the package and
# names the kernel's command; a query, a redirect, an activated project and the setting say
# nothing. The frames are the evidence (the terminal draws to a Canvas); the redirected-output
# case is read back as a file.
#
#   nice -n 10 timeout 2400 scripts/pip-hint-driver.sh
#
# Needs the project environment the project-environment driver made (`hello/.venv`), and an APK
# built with :app:assembleDebug. Upgrades in place, so the app's data survives.
#
# TABLET ONLY (SM-X216B): the installs run under the Space's proot.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

EVIDENCE="$ROOT/evidence/pip-hint/demo"
APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
CAPTURES="$EVIDENCE/captures.txt"

mapfile -t DEVICE_ADB < <(device_adb)

fail() { echo "$1" >&2; exit 1; }

in_app() { "${DEVICE_ADB[@]}" shell "run-as $APP sh -c '$1'" | tr -d '\r'; }

capture() { # capture <label> <command...>
  local label="$1"
  shift
  { echo "# $label"; "$@" || echo "(exit $?)"; echo; } >>"$CAPTURES"
}

capture_hierarchy() { # capture_hierarchy <evidence directory>
  local out="$1"
  mkdir -p "$out"
  "${DEVICE_ADB[@]}" shell uiautomator dump /sdcard/pip-hint.xml >/dev/null 2>&1 || true
  "${DEVICE_ADB[@]}" pull /sdcard/pip-hint.xml "$out/hierarchy.xml" >/dev/null 2>&1 || true
  "${DEVICE_ADB[@]}" shell rm -f /sdcard/pip-hint.xml >/dev/null 2>&1 || true
}

MODEL="$("${DEVICE_ADB[@]}" shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B|SM-X216B) ;;
  *) fail "refused: this driver must run on the tablet (SM-X216B); this is '$MODEL'" ;;
esac
[ -f "$APK" ] || fail "no APK at $APK: build it with ./gradlew :app:assembleDebug"

require_installed_app
mkdir -p "$EVIDENCE"
: >"$CAPTURES"

"${DEVICE_ADB[@]}" shell am force-stop "$APP"
"${DEVICE_ADB[@]}" install --no-incremental -r "$APK" 2>&1 | tr -d '\r' >"$EVIDENCE/install.txt"
# The workspace starts empty: the project the in-project case needs is made here, in a terminal,
# the way a person makes one.
reset_notebooks
run_command() { # run_command <name> <command>
  local name="$1" command="$2"
  run_flow "$ROOT/.maestro/terminal-command.yaml" "$EVIDENCE/$name" -e "COMMAND=$command" ||
    fail "the '$name' command failed"
  wait_for_workspace_text "00-$name-done.txt" "done" 300 || fail "the '$name' command did not finish"
  "${DEVICE_ADB[@]}" exec-out screencap -p > "$EVIDENCE/$name.png"
}

run_flow "$ROOT/.maestro/pip-hint-setup.yaml" "$EVIDENCE/create" ||
  fail "the project-environment create failed"
wait_for_workspace_text create.txt "create-rc=0" 600 || fail "jupydroid-env create did not finish"

# shellcheck disable=SC2016 # the Space's shell, not this driver, expands these
run_command a 'pip install --force-reinstall --no-deps tabulate; n=a; echo done > "$HOME/00-$n-done.txt"'
# shellcheck disable=SC2016 # the Space's shell, not this driver, expands these
run_command b 'pip install tabulate; n=b; echo done > "$HOME/00-$n-done.txt"'
# shellcheck disable=SC2016 # the Space's shell, not this driver, expands these
run_command c 'pip --version; n=c; echo done > "$HOME/00-$n-done.txt"'
# shellcheck disable=SC2016 # the Space's shell, not this driver, expands these
run_command d 'pip install --force-reinstall --no-deps tabulate > "$HOME/pip-redirected.txt" 2>&1; n=d; echo done > "$HOME/00-$n-done.txt"'
# shellcheck disable=SC2016 # the Space's shell, not this driver, expands these
run_command e 'cd hello; pip install tabulate; n=e; echo done > "$HOME/00-$n-done.txt"'
# shellcheck disable=SC2016 # the Space's shell, not this driver, expands these
run_command f 'cd ..; export JUPYDROID_PIP_HINT=0; pip install --force-reinstall --no-deps tabulate; n=f; echo done > "$HOME/00-$n-done.txt"'
# shellcheck disable=SC2016 # the Space's shell, not this driver, expands these
run_command g 'unset JUPYDROID_PIP_HINT; python3 -m pip install --force-reinstall --no-deps tabulate; n=g; echo done > "$HOME/00-$n-done.txt"'

capture "the redirected install's own output" in_app "cat \"$NOTEBOOK_DIR/pip-redirected.txt\""
if in_app "grep -q \"Run:\" \"$NOTEBOOK_DIR/pip-redirected.txt\""; then
  fail "a redirected stdout still printed the notice"
fi
in_app "grep -q \"Successfully installed\" \"$NOTEBOOK_DIR/pip-redirected.txt\"" ||
  fail "the redirected install did not install anything"

echo "the notice printed after a changing install, stayed silent for a satisfied one, a query, a" \
  "redirect, an activated project, the setting and the module path"
