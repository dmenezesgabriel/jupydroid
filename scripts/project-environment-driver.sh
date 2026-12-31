#!/usr/bin/env bash
# The demo of a project environment activating itself in a Space's terminal.
#
# The APK is installed over the one on the tablet, the project and its notebook are seeded, and
# six flows drive the real app: `jupydroid-env create hello` in a terminal; `cd hello` with
# `python`/`pip`, then out, then the documented switch; the project notebook importing what the
# terminal installed; a killed-and-relaunched app whose next terminal marks the project again; the
# switch set in Space Settings and surviving a Space restart; and the Space put back without it,
# at the start and again at the end. The terminal draws to a Canvas, so every answer is typed into the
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
# shellcheck source=scripts/reporting-helpers.sh
. "$ROOT/scripts/reporting-helpers.sh"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

EVIDENCE="$ROOT/evidence/project-environment/demo"
FLOWS="$ROOT/.maestro/project-environment"
APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
CAPTURES="$EVIDENCE/captures.txt"

mapfile -t DEVICE_ADB < <(device_adb)


in_app() { "${DEVICE_ADB[@]}" shell "run-as $APP sh -c '$1'" | tr -d '\r'; }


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
"${DEVICE_ADB[@]}" install --no-incremental -r "$APK" 2>&1 | tr -d '\r' >"$EVIDENCE/install.txt"
reset_notebooks
# The project folder is the notebook's own parent, so `jupydroid-env create hello` finds it.
seed_file "$ROOT/.maestro/fixtures/project-environment-imports.ipynb" "hello/imports.ipynb"

# The Space starts from the demo's own baseline: an earlier run that stopped between part 5 and
# part 6 leaves this demo's variable set, and every `cd` after it would be unmarked before part 5.
run_flow "$FLOWS-part6-restore.yaml" "$EVIDENCE/baseline" || fail "the baseline flow failed"

run_flow "$FLOWS-part1-create.yaml" "$EVIDENCE/create" || fail "part 1 failed"
capture_hierarchy "$EVIDENCE/create"
wait_for_workspace_text create.txt "create-rc=0" 600 ||
  fail "jupydroid-env create did not finish successfully"
capture "$CAPTURES" "create.txt, as the terminal wrote it" in_app "cat \"$NOTEBOOK_DIR/create.txt\""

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
capture "$CAPTURES" "cd cost: 200 inside the project" echo "${inside_seconds}s"
capture "$CAPTURES" "cd cost: 100 re-entries into the project" echo "${reentry_seconds}s"
capture "$CAPTURES" "cd cost: 200 beside a plain folder" echo "${plain_seconds}s"
awk -v v="$inside_seconds" 'BEGIN { exit !(v < 10) }' ||
  fail "2000 cd's inside the project took ${inside_seconds}s; expected under 10s"
awk -v v="$reentry_seconds" 'BEGIN { exit !(v < 10) }' ||
  fail "100 re-entries into the project took ${reentry_seconds}s; expected under 10s"
awk -v v="$plain_seconds" 'BEGIN { exit !(v < 10) }' ||
  fail "2000 cd's beside a plain folder took ${plain_seconds}s; expected under 10s"
for file in prompt-inside.txt prompt-outside.txt prompt-off.txt env-inside.txt env-outside.txt env-off.txt \
  pip.txt apk.txt cd-inside.txt cd-reentry.txt cd-plain.txt; do
  capture "$CAPTURES" "$file" in_app "cat \"$NOTEBOOK_DIR/$file\""
done

run_flow "$FLOWS-part3-notebook.yaml" "$EVIDENCE/notebook" || fail "part 3 failed"
capture_hierarchy "$EVIDENCE/notebook"

# The environment lives on disk, not in the app's memory: a killed app loses nothing, and a new
# terminal's `cd hello` marks the prompt again with no create.
"${DEVICE_ADB[@]}" shell am force-stop "$APP"
run_flow "$FLOWS-part4-persist.yaml" "$EVIDENCE/persist" || fail "part 4 failed"
capture_hierarchy "$EVIDENCE/persist"
wait_for_workspace_text hello/persist-prompt.txt "(hello) " 120 ||
  fail "the prompt after the relaunch does not lead with (hello)"
wait_for_workspace_text hello/persist-env.txt "/home/jupydroid/hello/.venv" 60 ||
  fail "python after the relaunch is not the project's environment"
capture "$CAPTURES" "persist-prompt.txt" in_app "cat \"$NOTEBOOK_DIR/hello/persist-prompt.txt\""
capture "$CAPTURES" "persist-env.txt" in_app "cat \"$NOTEBOOK_DIR/hello/persist-env.txt\""

# The documented switch, set where the docs put it - Space Settings -> Environment variables -
# and surviving the Space's restart.
run_flow "$FLOWS-part5-setting.yaml" "$EVIDENCE/setting" || fail "part 5 failed"
capture_hierarchy "$EVIDENCE/setting"
wait_for_workspace_text hello/settings-env.txt "/usr" 60 ||
  fail "python3 with the Space's JUPYDROID_PROJECT_ENV=0 is not the Space's own"
prompt_setting="$(in_app "cat \"$NOTEBOOK_DIR/hello/settings-prompt.txt\"")"
case "$prompt_setting" in
  "(hello) "*) fail "the prompt still marks the project with JUPYDROID_PROJECT_ENV=0 set in Space Settings" ;;
esac
capture "$CAPTURES" "settings-prompt.txt" in_app "cat \"$NOTEBOOK_DIR/hello/settings-prompt.txt\""
capture "$CAPTURES" "settings-env.txt" in_app "cat \"$NOTEBOOK_DIR/hello/settings-env.txt\""

# The device is the user's own: leave the Space without this demo's variable, and running.
run_flow "$FLOWS-part6-restore.yaml" "$EVIDENCE/restore" || fail "part 6 failed"
capture_hierarchy "$EVIDENCE/restore"

echo "the project's environment activated on cd, pip installed into it, its kernel imported tabulate," \
  "cd .. returned the Space's python3, a relaunched app marked the project again, and the Space's" \
  "own JUPYDROID_PROJECT_ENV=0 turned the mark off across a restart"
