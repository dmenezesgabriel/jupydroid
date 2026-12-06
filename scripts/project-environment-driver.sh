#!/usr/bin/env bash
# The demo of a project environment activating itself in a Space's terminal.
#
# The APK is installed over the one on the tablet, the project and its notebook are seeded, and
# three flows drive the real app: `jupydroid-env create hello` in a terminal; `cd hello` with
# `python`/`pip`, then out, then the documented switch; and the project notebook importing what
# the terminal installed. The terminal draws to a Canvas, so every answer is typed into the
# workspace and read back through run-as (`docs/architecture/cross-cutting.md` §8.6).
#
#   nice -n 10 timeout 2400 scripts/project-environment-driver.sh
#
# Build first: ./gradlew :app:assembleDebug. Upgrades in place (`adb install -r`), so the app's
# data, and every sign-in in it, stays.
#
# TABLET ONLY (SM-X216B): the create and the cell run on the arm64 rootfs and the gnu payload.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

EVIDENCE="$ROOT/evidence/project-environment/demo"
FLOWS="$ROOT/.maestro/project-environment"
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

# Waits until a cd-cost file holds its two clock readings, so an empty file cannot read as 0.00s.
wait_for_cd_reading() { # wait_for_cd_reading <file> <timeout seconds>
  local path="$1" timeout="$2" elapsed=0 reading from to
  while [ "$elapsed" -lt "$timeout" ]; do
    reading="$(in_app "cat \"$NOTEBOOK_DIR/$path\" 2>/dev/null" || true)"
    read -r from to <<<"$reading"
    if [ -n "$from" ] && [ -n "$to" ]; then return 0; fi
    sleep 2
    elapsed=$((elapsed + 2))
  done
  return 1
}

capture_hierarchy() { # capture_hierarchy <evidence directory>
  local out="$1"
  mkdir -p "$out"
  "${DEVICE_ADB[@]}" shell uiautomator dump /sdcard/project-environment.xml >/dev/null 2>&1 || true
  "${DEVICE_ADB[@]}" pull /sdcard/project-environment.xml "$out/hierarchy.xml" >/dev/null 2>&1 || true
  "${DEVICE_ADB[@]}" shell rm -f /sdcard/project-environment.xml >/dev/null 2>&1 || true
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
"${DEVICE_ADB[@]}" install -r "$APK" 2>&1 | tr -d '\r' >"$EVIDENCE/install.txt"
reset_notebooks
# The project folder is the notebook's own parent, so `jupydroid-env create hello` finds it.
seed_file "$ROOT/.maestro/fixtures/project-environment-imports.ipynb" "hello/imports.ipynb"

run_flow "$FLOWS-part1-create.yaml" "$EVIDENCE/create" || fail "part 1 failed"
capture_hierarchy "$EVIDENCE/create"
wait_for_workspace_text create.txt "create-rc=0" 600 ||
  fail "jupydroid-env create did not finish successfully"
capture "create.txt, as the terminal wrote it" in_app "cat \"$NOTEBOOK_DIR/create.txt\""

run_flow "$FLOWS-part2-activate.yaml" "$EVIDENCE/activate" || fail "part 2 failed"
capture_hierarchy "$EVIDENCE/activate"
wait_for_workspace_text prompt-inside.txt "(hello) " 60 ||
  fail "the prompt inside the project does not lead with (hello)"
wait_for_workspace_text env-inside.txt "/home/jupydroid/hello/.venv" 60 ||
  fail "python inside the project is not the environment's"
wait_for_workspace_text pip.txt "Successfully installed tabulate" 120 ||
  fail "pip inside the project installed nothing"
wait_for_workspace_text pip.txt "pip-rc=0" 60 ||
  fail "pip inside the project did not exit 0"
wait_for_workspace_text env-outside.txt "/usr" 60 ||
  fail "python3 after cd .. is not the Space's"
wait_for_workspace_text apk.txt "outside-rc=0" 60 ||
  fail "apk after cd .. did not answer"
in_app "test -s \"$NOTEBOOK_DIR/prompt-off.txt\"" ||
  fail "the prompt was not written with JUPYDROID_PROJECT_ENV=0"
prompt_off="$(in_app "cat \"$NOTEBOOK_DIR/prompt-off.txt\"")"
case "$prompt_off" in
  "(hello) "*) fail "the prompt still marks the project with JUPYDROID_PROJECT_ENV=0" ;;
esac
wait_for_workspace_text env-off.txt "/usr" 60 ||
  fail "python3 with JUPYDROID_PROJECT_ENV=0 is not the Space's"
for cd_file in cd-inside.txt cd-reentry.txt cd-plain.txt; do
  wait_for_cd_reading "$cd_file" 120 || fail "the cd cost in $cd_file was not measured"
done
read -r inside_from inside_to < <(in_app "cat \"$NOTEBOOK_DIR/cd-inside.txt\"")
read -r reentry_from reentry_to < <(in_app "cat \"$NOTEBOOK_DIR/cd-reentry.txt\"")
read -r plain_from plain_to < <(in_app "cat \"$NOTEBOOK_DIR/cd-plain.txt\"")
inside_seconds="$(awk -v from="$inside_from" -v to="$inside_to" 'BEGIN { printf "%.2f", to - from }')"
reentry_seconds="$(awk -v from="$reentry_from" -v to="$reentry_to" 'BEGIN { printf "%.2f", to - from }')"
plain_seconds="$(awk -v from="$plain_from" -v to="$plain_to" 'BEGIN { printf "%.2f", to - from }')"
capture "cd cost: 200 inside the project" echo "${inside_seconds}s"
capture "cd cost: 100 re-entries into the project" echo "${reentry_seconds}s"
capture "cd cost: 200 beside a plain folder" echo "${plain_seconds}s"
awk -v v="$inside_seconds" 'BEGIN { exit !(v < 10) }' ||
  fail "2000 cd's inside the project took ${inside_seconds}s; expected under 10s"
awk -v v="$reentry_seconds" 'BEGIN { exit !(v < 10) }' ||
  fail "100 re-entries into the project took ${reentry_seconds}s; expected under 10s"
awk -v v="$plain_seconds" 'BEGIN { exit !(v < 10) }' ||
  fail "2000 cd's beside a plain folder took ${plain_seconds}s; expected under 10s"
for file in prompt-inside.txt prompt-outside.txt prompt-off.txt env-inside.txt env-outside.txt env-off.txt \
  pip.txt apk.txt cd-inside.txt cd-reentry.txt cd-plain.txt; do
  capture "$file" in_app "cat \"$NOTEBOOK_DIR/$file\""
done

run_flow "$FLOWS-part3-notebook.yaml" "$EVIDENCE/notebook" || fail "part 3 failed"
capture_hierarchy "$EVIDENCE/notebook"

echo "the project's environment activated on cd, pip installed into it, its kernel imported tabulate," \
  "and cd .. returned the Space's python3"
