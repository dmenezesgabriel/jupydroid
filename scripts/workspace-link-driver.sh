#!/usr/bin/env bash
# Evidence: a link that leaves the workspace is an entry - listed, refused when followed, removed
# when deleted - and a broken link holds the name a creation would otherwise take.
#
# The two links are fixtures made with `run-as`, the same access a seeded notebook uses: the defect
# is in the app's addressing, not in the shell that could also make one. No cell runs, so the
# emulator would answer, but the workspace's parent chain is real app data on either device and the
# item's demo device is the tablet.
#
# The flow proves what the browser shows; these checks prove the filesystem, because a row that
# leaves a list is not the same claim as a link that left the disk:
#
#   - `escape` is gone entirely, so the delete unlinked it;
#   - `follow` is still a symlink, so the refusal never removed the entry it refused;
#   - `untitled.py` is still a symlink, so the creation did not overwrite it;
#   - `untitled1.py` is a regular file, so the next name in the series was really written.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
EVIDENCE="$ROOT/evidence/workspace-link"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

mapfile -t adb < <(device_adb)
MODEL="$("${adb[@]}" shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B|SM-X216B) ;;
  *) echo "refused: this driver must run on the tablet (SM-X216B); this is '$MODEL'"; exit 1 ;;
esac

PRIOR_AUTO_ROTATION="$("${adb[@]}" shell settings get system accelerometer_rotation | tr -d '\r')"
PRIOR_ROTATION="$("${adb[@]}" shell settings get system user_rotation | tr -d '\r')"
PRIOR_FONT_SCALE="$("${adb[@]}" shell settings get system font_scale | tr -d '\r')"
# shellcheck disable=SC2329 # invoked by the EXIT trap below
restore_device() {
  "${adb[@]}" shell settings put system user_rotation "$PRIOR_ROTATION"
  "${adb[@]}" shell settings put system accelerometer_rotation "$PRIOR_AUTO_ROTATION"
  "${adb[@]}" shell settings put system font_scale "$PRIOR_FONT_SCALE"
}
trap restore_device EXIT

# A relative target on purpose: `../../../..` from the workspace is the app's `files/` directory,
# which is what a person reaches with `ln -s` from the Space's own shell. An absolute target would
# mean the *device* root to the app and the *Space's* root to the shell - two different trees.
seed_link() { # seed_link <path> <target>
  local path="$1" target="$2"
  # Parents included, as `seed_file` does: the workspace is created by the app on first launch, so
  # a driver that seeds before it may be the first thing to name it.
  "${adb[@]}" shell run-as "$APP" mkdir -p "$(dirname "$NOTEBOOK_DIR/$path")"
  # One quoted string, the way `reset_notebooks` runs a shell: `adb shell` re-parses what it is
  # given, so separate arguments lose the quotes and the `ln` would run from `/` instead.
  "${adb[@]}" shell "run-as $APP sh -c 'cd \"$NOTEBOOK_DIR\" && ln -sfn \"$target\" \"$path\"'"
  "${adb[@]}" shell "run-as $APP sh -c 'test -L \"$NOTEBOOK_DIR/$path\"'" ||
    { echo "the link did not land at $NOTEBOOK_DIR/$path"; exit 1; }
}

on_disk() { "${adb[@]}" shell run-as "$APP" "test -e \"$NOTEBOOK_DIR/$1\""; }
is_link() { "${adb[@]}" shell run-as "$APP" "test -L \"$NOTEBOOK_DIR/$1\""; }
is_file() { "${adb[@]}" shell run-as "$APP" "test -f \"$NOTEBOOK_DIR/$1\""; }

reset_notebooks
seed_link "escape" "../../../.."
seed_link "follow" "../../../.."
seed_link "untitled.py" "nowhere.py"

"${adb[@]}" logcat -c
run_flow "$ROOT/.maestro/workspace-link-containment.yaml" "$EVIDENCE"
"${adb[@]}" logcat -d -s JupydroidSpace AndroidRuntime >"$EVIDENCE/logcat.txt" 2>/dev/null || true

# The delete unlinked the entry: neither the link nor anything it named is there any more.
if on_disk "escape" || is_link "escape"; then
  echo "escape is still on disk after the delete" >&2
  "${adb[@]}" shell run-as "$APP" ls -l "$NOTEBOOK_DIR" >&2
  exit 1
fi
echo "the deleted link is gone from the disk"

is_link "follow" || {
  echo "follow is no longer a symlink; the refused tap changed the entry" >&2
  exit 1
}
echo "the link that was only followed is still there"

is_link "untitled.py" || {
  echo "untitled.py is no longer a symlink; the creation wrote over the name" >&2
  "${adb[@]}" shell run-as "$APP" ls -l "$NOTEBOOK_DIR" >&2
  exit 1
}
echo "the broken link kept its name"

if ! is_file "untitled1.py" || is_link "untitled1.py"; then
  echo "untitled1.py is not the regular file the creation reported" >&2
  "${adb[@]}" shell run-as "$APP" ls -l "$NOTEBOOK_DIR" >&2
  exit 1
fi
echo "the creation took the next name and wrote a real file"

if grep -q "FATAL EXCEPTION" "$EVIDENCE/logcat.txt"; then
  echo "the app crashed during the flow:" >&2
  grep -A5 "FATAL EXCEPTION" "$EVIDENCE/logcat.txt" >&2
  exit 1
fi
echo "logcat holds no FATAL EXCEPTION for the app"
