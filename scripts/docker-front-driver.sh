#!/usr/bin/env bash
# `docker` answering in a real terminal - the front's on-device proof.
#
# TABLET ONLY (SM-X216B). The emulator ships no rootfs, so its terminal has no shell and a green
# run there would say nothing - `space-python-driver.sh`'s own rule.
#
# **The flow is not the oracle.** The terminal draws to a `Canvas`, so no Maestro assertion reads
# a character off it. The flow redirects each command's output to `docker-front.txt`; this driver
# reads it back with `run-as` and asserts: version names the engine, pull lands the image, `run`
# returns a magic string only the guest could print, `images` lists it, and a wrong `--network`
# is declined rather than silently routed.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

MODEL="$("$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B|SM-X216B) ;;
  *) echo "refused: this driver must run on the tablet (SM-X216B); this is '$MODEL'"; exit 1 ;;
esac

OUT="$ROOT/evidence/docker-front"
WS="files/spaces/base/home/jupydroid"
echo "=== the docker front, in a real terminal, on $MODEL ==="

reset_notebooks
run_flow "$ROOT/.maestro/docker-front.yaml" "$OUT"

read_ws() {
  "$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell \
    "run-as $APP sh -c 'test -f \"$WS/$1\" && cat \"$WS/$1\" || echo \"<absent>\"'" | tr -d '\r'
}

# The pull's download can outrun the flow's waits; poll for the flow's own DONE marker.
deadline=$((SECONDS + 300))
while :; do
  transcript="$(read_ws docker-front.txt)"
  case "$transcript" in
    *DONE*) break ;;
  esac
  [ "$SECONDS" -lt "$deadline" ] || { echo "FAIL: the transcript never reached DONE:"; echo "$transcript"; exit 1; }
  sleep 5
done

echo "--- docker-front.txt ---"
echo "$transcript" | tee "$OUT/what-docker-answered.txt"

fail=0
case "$transcript" in
  *"proot-distro"*"vrc=0"*) echo "PASS: docker version names the engine" ;;
  *) echo "FAIL: docker version: $transcript"; fail=1 ;;
esac
case "$transcript" in
  *"pullrc=0"*) echo "PASS: docker pull alpine landed" ;;
  *) echo "FAIL: docker pull"; fail=1 ;;
esac
case "$transcript" in
  *"docker-front-magic-42"*"runrc=0"*) echo "PASS: docker run returned the guest's own line" ;;
  *) echo "FAIL: docker run: the guest's line never came back"; fail=1 ;;
esac
case "$transcript" in
  *alpine*"netrc="*) echo "PASS: docker images lists the pulled image" ;;
  *) echo "FAIL: docker images"; fail=1 ;;
esac
case "$transcript" in
  *"--network"*"netrc=0"*) echo "FAIL: --network bridge was accepted" ; fail=1 ;;
  *"--network"*) echo "PASS: --network bridge is declined by name" ;;
  *) echo "FAIL: --network bridge produced no verdict"; fail=1 ;;
esac
exit "$fail"
