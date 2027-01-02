#!/usr/bin/env bash
# The tablet demo: on a fresh scratch Space with no Chat harness installed, an empty chat
# explains why the composer is disabled and offers "Open Space Settings"; tapping it asks before
# stopping the running Space (Cancel keeps it running in Chat), and confirming "Stop and open
# Settings" opens that Space's Settings dialog at its Harnesses section, with both harness rows
# still "Not installed". No Install is pressed and nothing is signed in. The relaunch opens the
# persisted chat, sees the same state, and shows it in Light, Dark and portrait one-pane; the
# scratch Space is deleted at cleanup.
#
#   STEP=create|open|relaunch|portrait|delete|all scripts/chat-no-harness-driver.sh
#
# One STEP per `devjob --device R9XX6051KZZ timeout 290` hold keeps the tablet hold short; evidence
# stays in the local gitignored chat-no-harness directory (ADR-0132).
#
# TABLET ONLY (SM-X216B): the Chat is answered by the Space's real jupyter_server and the harness
# probe runs through the Space's proot shell, which only arm64 ships a rootfs for.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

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

EVIDENCE="${EVIDENCE_ROOT:-$ROOT/evidence/chat-no-harness}"
FLOWS="$ROOT/.maestro/chat-no-harness"
STEP="${STEP:-all}"
SCRATCH_NAME="jd137"
mapfile -t DEVICE_ADB < <(device_adb)

mkdir -p "$EVIDENCE"
trap restore_rotation EXIT

scratch_id() {
  local id config
  while read -r id; do
    [ -n "$id" ] || continue
    config="$(
      "${DEVICE_ADB[@]}" shell "run-as $APP cat 'files/spaces/$id/config.json' 2>/dev/null" | tr -d '\r' || true
    )"
    [ -n "$config" ] || continue
    if python3 -c 'import json,sys; raise SystemExit(0 if json.loads(sys.stdin.read()).get("name") == sys.argv[1] else 1)' \
      "$SCRATCH_NAME" <<<"$config"; then
      printf '%s\n' "$id"
      return 0
    fi
  done < <("${DEVICE_ADB[@]}" shell "run-as $APP ls files/spaces 2>/dev/null" | tr -d '\r' | grep -v '^\.' || true)
  return 1
}

step_create() {
  rotate_to 1
  run_flow "$FLOWS-part1-create.yaml" "$EVIDENCE/01-create"
  record_device "$EVIDENCE/01-create"
  local id
  id="$(scratch_id || true)"
  [ -n "$id" ] || { echo "no scratch Space '$SCRATCH_NAME' appeared after create" >&2; exit 1; }
  printf '%s' "$id" >"$EVIDENCE/scratch-id.txt"
  echo "scratch Space $SCRATCH_NAME is $id"
}

step_open() {
  rotate_to 1
  run_flow "$FLOWS-part2-open-and-point.yaml" "$EVIDENCE/02-open-and-point"
  record_device "$EVIDENCE/02-open-and-point"
}

step_relaunch() {
  echo "force-stopping $APP to simulate a kill before the relaunch" >"$EVIDENCE/03-relaunch-kill.txt"
  "${DEVICE_ADB[@]}" shell am force-stop "$APP"
  "${DEVICE_ADB[@]}" logcat -c
  rotate_to 1
  run_flow "$FLOWS-part3-relaunch-and-themes.yaml" "$EVIDENCE/03-relaunch-and-themes"
  record_device "$EVIDENCE/03-relaunch-and-themes"
}

step_portrait() {
  rotate_to 0
  run_flow "$FLOWS-part4-portrait.yaml" "$EVIDENCE/04-portrait"
  record_device "$EVIDENCE/04-portrait"
}

step_delete() {
  rotate_to 1
  run_flow "$FLOWS-part5-delete.yaml" "$EVIDENCE/05-delete"
  record_device "$EVIDENCE/05-delete"
  local id
  id="$(scratch_id || true)"
  if [ -n "$id" ]; then
    echo "scratch Space '$SCRATCH_NAME' ($id) still exists after delete" >&2
    exit 1
  fi
  echo "scratch Space '$SCRATCH_NAME' is gone" | tee "$EVIDENCE/05-delete/cleanup.txt"
}

run_step() {
  case "$1" in
    create) step_create ;;
    open) step_open ;;
    relaunch) step_relaunch ;;
    portrait) step_portrait ;;
    delete) step_delete ;;
    *) echo "unknown STEP '$1'; expected create, open, relaunch, portrait, delete or all" >&2; exit 2 ;;
  esac
}

if [ "$STEP" = "all" ]; then
  for part in create open relaunch portrait delete; do
    run_step "$part"
  done
else
  run_step "$STEP"
fi
