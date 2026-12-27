#!/usr/bin/env bash
# A Space's first start extracts the image and the glibc overlay over it: the one path that writes
# 45,553 archive members, and the one the extractor's containment guard stands on (ADR-0207). A
# member the guard refuses fails that start whole, so a Space that starts, lists a seeded notebook,
# answers `print(6 * 7)` with `42`, stops and deletes is the shipped payload passing the guard on
# the device.
#
#   scripts/archive-containment-demo-driver.sh
#
# TABLET ONLY (SM-X216B): the cell must run on a real kernel, and on x86_64 the app falls back to
# FakeKernelGateway, which echoes the cell's source back.
#
# It creates one Space of its own ("Sealed") and deletes it again, so the device keeps every Space
# it had. It does force-stop the app and clear its own new Space's home, never base's workspace.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

EVIDENCE="${EVIDENCE_ROOT:-$ROOT/evidence/archive-containment/demo}"
FLOWS="$ROOT/.maestro/archive-containment"
APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
# The overlay's interpreter, at the path the app's own installed check reads (SpaceGnuImageInstaller).
GNU_INTERPRETER="opt/gnu/python/bin/python3.12"
mkdir -p "$EVIDENCE"
mapfile -t DEVICE < <(device_adb)

fail() { echo "$1" >&2; exit 1; }

model="$("${DEVICE[@]}" shell getprop ro.product.model | tr -d '\r')"
case "$model" in
  SM_X216B | SM-X216B) ;;
  *) fail "refused: this driver must run on the tablet (SM-X216B); this is '$model'" ;;
esac

# The device's own settings, read before anything touches it and put back on the way out.
setting() { "${DEVICE[@]}" shell settings get system "$1" | tr -d '\r'; }
USER_ROTATION="$(setting user_rotation)"
ACCELEROMETER_ROTATION="$(setting accelerometer_rotation)"
FONT_SCALE="$(setting font_scale)"
restore_device() {
  "${DEVICE[@]}" shell settings put system user_rotation "$USER_ROTATION"
  "${DEVICE[@]}" shell settings put system accelerometer_rotation "$ACCELEROMETER_ROTATION"
  "${DEVICE[@]}" shell settings put system font_scale "$FONT_SCALE"
}
trap restore_device EXIT

# The screen's hierarchy into <dir>/hierarchy.xml, for the node bounds beside each frame.
dump_hierarchy() {
  local dir="$1"
  mkdir -p "$dir"
  "${DEVICE[@]}" shell uiautomator dump /sdcard/archive-containment.xml >/dev/null
  "${DEVICE[@]}" shell cat /sdcard/archive-containment.xml >"$dir/hierarchy.xml"
  "${DEVICE[@]}" shell rm -f /sdcard/archive-containment.xml
}

# A command's own output into [file], under [label]. A failing command is recorded and does not end
# the run: the reading is evidence first, and the assertions below say what it has to show.
capture() { # capture <file> <label> <command...>
  local file="$1" label="$2" status=0
  shift 2
  { echo "# $label"; "$@" 2>&1 | tr -d '\r'; } >>"$file" || status=$?
  echo "(exit $status)" >>"$file"
}

# The installed APK's bytes against the one just built, so the device is proven to run this build.
install_build() {
  [ -f "$APK" ] || fail "no APK at $APK: build it with ./gradlew :app:assembleDebug"
  "${DEVICE[@]}" install --no-incremental -r "$APK" 2>&1 | tr -d '\r' >"$EVIDENCE/install.txt"
  local remote
  remote="$("${DEVICE[@]}" shell pm path "$APP" | tr -d '\r' | sed 's/^package://' | sed -n 1p)"
  "${DEVICE[@]}" pull "$remote" "$EVIDENCE/installed.apk" >/dev/null 2>&1
  {
    echo "# built"
    sha256sum "$APK" | cut -d' ' -f1
    echo "# installed ($remote)"
    sha256sum "$EVIDENCE/installed.apk" | cut -d' ' -f1
  } >"$EVIDENCE/apk-sha256.txt"
  rm -f "$EVIDENCE/installed.apk"
  [ "$(sed -n 2p "$EVIDENCE/apk-sha256.txt")" = "$(sed -n 4p "$EVIDENCE/apk-sha256.txt")" ] ||
    fail "the device is not running this build: $(cat "$EVIDENCE/apk-sha256.txt")"
}

spaces_now() { "${DEVICE[@]}" shell "run-as $APP ls -1 files/spaces" | tr -d '\r' | sort; }

# One path inside the Space, as the app's own shell sees it.
in_space() { "${DEVICE[@]}" shell "run-as $APP test $1 \"files/spaces/$SEALED/$2\""; }

# The Space's tree, weighed: a refused member's start fails whole, so this is what a complete one
# leaves - the interpreter the image's own python is, the overlay's CPython, and a guest-rooted
# link the extractor created as stated.
require_tree() {
  local tree="$EVIDENCE/part2-run/tree.txt"
  capture "$tree" "python3 in the Space" "${DEVICE[@]}" shell "run-as $APP ls -l files/spaces/$SEALED/usr/bin/python3"
  capture "$tree" "the overlay's CPython" "${DEVICE[@]}" shell "run-as $APP ls -l files/spaces/$SEALED/$GNU_INTERPRETER"
  capture "$tree" "bin/cat's target" "${DEVICE[@]}" shell "run-as $APP readlink files/spaces/$SEALED/bin/cat"
  capture "$tree" "entries under the Space" "${DEVICE[@]}" shell "run-as $APP sh -c 'find files/spaces/$SEALED | wc -l'"
  capture "$tree" "the Space's size" "${DEVICE[@]}" shell "run-as $APP du -sh files/spaces/$SEALED"
  in_space -x "usr/bin/python3" || fail "the image's python3 is missing from the Space"
  in_space -x "$GNU_INTERPRETER" || fail "the overlay's CPython is missing from the Space"
  [ "$("${DEVICE[@]}" shell "run-as $APP readlink files/spaces/$SEALED/bin/cat" | tr -d '\r')" = "/bin/busybox" ] ||
    fail "bin/cat does not carry the target the image states"
}

# Each flow's own capture, not the device's buffer: five minutes of the whole system's log rotates
# a 256 KB ring, so the end-of-run reading had already lost the run's server line.
require_no_crash() {
  local logged=(
    "$EVIDENCE/part1-create/logcat.txt"
    "$EVIDENCE/part2-run/logcat.txt"
    "$EVIDENCE/part3-stop/logcat.txt"
    "$EVIDENCE/part4-delete/logcat.txt"
  )
  local log
  grep -q "jupyter_server listening on" "${logged[1]}" ||
    fail "no server listened in the run's own log: $(grep -c JupydroidSpace "${logged[1]}") JupydroidSpace lines"
  for log in "${logged[@]}"; do
    if grep -A 5 "FATAL EXCEPTION" "$log" | grep -q "com.jupydroid"; then
      fail "the app crashed during $(basename "$(dirname "$log")"); see $log"
    fi
  done
  "${DEVICE[@]}" logcat -d -s JupydroidSpace AndroidRuntime >"$EVIDENCE/logcat-tail.txt"
}

require_installed_app
install_build
"${DEVICE[@]}" logcat -c
spaces_before="$(spaces_now)"

run_flow "$FLOWS-create.yaml" "$EVIDENCE/part1-create" || exit 1
dump_hierarchy "$EVIDENCE/part1-create"
spaces_after="$(spaces_now)"
SEALED="$(comm -13 <(printf '%s\n' "$spaces_before") <(printf '%s\n' "$spaces_after") | grep '^space-' | sed -n 1p || true)"
[ -n "$SEALED" ] || fail "no Space directory appeared; before: $spaces_before / after: $spaces_after"
echo "the run's own Space is $SEALED" | tee "$EVIDENCE/space-id.txt"
export SEALED

# The notebook is seeded before the first start, so the extract runs over a home that is not the
# image's own - and the cell is what proves the tree it wrote is whole. The reset is this Space's
# own home, empty by construction; base's workspace is not this demo's.
NOTEBOOK_DIR="files/spaces/$SEALED/home/jupydroid"
reset_notebooks
seed_notebook "$ROOT/.maestro/fixtures/real-kernel.ipynb" "Sealed Kernel"
mkdir -p "$EVIDENCE/part2-run"
capture "$EVIDENCE/part2-run/before-the-start.txt" "the Space before its first start" \
  "${DEVICE[@]}" shell "run-as $APP ls -R files/spaces/$SEALED"

run_flow "$FLOWS-run.yaml" "$EVIDENCE/part2-run" -e SEALED="$SEALED" || exit 1
dump_hierarchy "$EVIDENCE/part2-run"
require_tree

run_flow "$FLOWS-stop.yaml" "$EVIDENCE/part3-stop" -e SEALED="$SEALED" || exit 1
dump_hierarchy "$EVIDENCE/part3-stop"

run_flow "$FLOWS-delete.yaml" "$EVIDENCE/part4-delete" -e SEALED="$SEALED" || exit 1
dump_hierarchy "$EVIDENCE/part4-delete"
"${DEVICE[@]}" shell "run-as $APP test -e files/spaces/$SEALED" &&
  fail "the Space's directory is still on the device after its delete"
require_no_crash

record_device "$EVIDENCE"
python3 "$ROOT/scripts/scrub_device_secrets.py" "$EVIDENCE"
echo "Sealed was created, installed from the shipped payloads, answered 42 from its own kernel,"
echo "stopped and deleted - with no crash and no member refused (ADR-0207)."
