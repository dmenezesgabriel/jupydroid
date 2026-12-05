#!/usr/bin/env bash
# The whole docker demo in a real terminal - pull, run, build, `-it`, a web framework
# served from inside a container and reached in the device browser, and a relaunch.
#
# TABLET ONLY (SM-X216B). The emulator ships no rootfs, so its terminal has no shell and a
# green run there would say nothing - `space-python-driver.sh`'s own rule.
#
# **The flow is not the oracle.** The terminal draws to a `Canvas`, so no Maestro assertion
# reads a character off it. The flow redirects each command's output to `docker-demo.txt`;
# this driver reads it back with `run-as` and asserts: the pull landed and is timed, the
# guest printed its own line and ran the curl its `apk add` installed, the Dockerfile the
# terminal wrote built an image whose CMD answers, the interactive guest wrote into its
# own rootfs (read back through the container's directory, which only a live `sh` could
# touch), a fastapi/uvicorn image built and its server answered on the device's own
# loopback (and `10-browser-reaches-the-container.png` is the frame to look at), and
# pulled + built images still list and run after a Space relaunch.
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

OUT="$ROOT/evidence/docker-demo"
WS="files/spaces/base/home/jupydroid"
IT_PROOF="$WS/.local/share/proot-distro/containers/alpine/rootfs/root/it-proof.txt"
echo "=== the docker demo, in a real terminal, on $MODEL ==="

reset_notebooks
# A stale proof file or transcript would lie about this run; both are cleared first.
"$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell \
  "run-as $APP rm -f '$IT_PROOF' '$WS/docker-demo.txt'"
run_flow "$ROOT/.maestro/docker-demo.yaml" "$OUT"

read_ws() {
  "$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell \
    "run-as $APP sh -c 'test -f \"$WS/$1\" && cat \"$WS/$1\" || echo \"<absent>\"'" | tr -d '\r'
}

# Pull, build and the relaunch can outrun the flow's waits; poll for the flow's DONE marker.
deadline=$((SECONDS + 1500))
while :; do
  transcript="$(read_ws docker-demo.txt)"
  case "$transcript" in
    *DONE*) break ;;
  esac
  [ "$SECONDS" -lt "$deadline" ] || { echo "FAIL: the transcript never reached DONE:"; echo "$transcript"; exit 1; }
  sleep 5
done

echo "--- docker-demo.txt ---"
echo "$transcript" | tee "$OUT/what-docker-answered.txt"

fail=0
case "$transcript" in
  *"pullrc=0"*"pull="*s*) echo "PASS: docker pull alpine landed, timed" ;;
  *) echo "FAIL: docker pull"; fail=1 ;;
esac
case "$transcript" in
  *"demo-magic-42"*"curl"*"runrc=0"*) echo "PASS: run printed the guest's line and its apk-installed curl" ;;
  *) echo "FAIL: docker run with apk add"; fail=1 ;;
esac
case "$transcript" in
  *"buildrc=0"*"build="*s*) echo "PASS: docker build -t pybox built, timed" ;;
  *) echo "FAIL: docker build"; fail=1 ;;
esac
case "$transcript" in
  *"pyboxrc=0"*) echo "PASS: docker run pybox ran the built image's CMD" ;;
  *) echo "FAIL: docker run pybox"; fail=1 ;;
esac
proof="$("$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell \
  "run-as $APP sh -c 'test -f \"$IT_PROOF\" && cat \"$IT_PROOF\" || echo \"<absent>\"'" | tr -d '\r')"
case "$proof" in
  *"it-magic-42"*) echo "PASS: the interactive guest wrote into its own rootfs" ;;
  *) echo "FAIL: -it session left no proof file (got: $proof)"; fail=1 ;;
esac
case "$transcript" in
  *"webboxrc=0"*"web="*s*) echo "PASS: the fastapi/uvicorn image built, timed" ;;
  *) echo "FAIL: docker build -t webbox"; fail=1 ;;
esac
# The serving proof is a device client's request answered - the browser's `GET / 200 OK`
# lands in uvicorn's own access log inside the transcript - or the Space-side probe's page.
case "$transcript" in
  *"web-hello-from-docker-42"*|*"GET / HTTP/1.1\" 200"*) echo "PASS: the container's server answered a device client" ;;
  *) echo "FAIL: the web framework did not answer"; fail=1 ;;
esac
if [ -s "$OUT/10-browser-reaches-the-container.png" ]; then
  echo "PASS: the browser frame exists - look at it"
else
  echo "FAIL: no browser screenshot at $OUT/10-browser-reaches-the-container.png"; fail=1
fi
case "$transcript" in
  *"relaunch-magic"*"relaunchrc=0"*) echo "PASS: the built image still runs after the relaunch" ;;
  *) echo "FAIL: relaunch run"; fail=1 ;;
esac
relaunched="${transcript##*PHASE1}"
case "$relaunched" in
  *"pybox"*"webbox"*|*"webbox"*"pybox"*) echo "PASS: pulled and built images list after relaunch" ;;
  *) echo "FAIL: post-relaunch images/ps"; fail=1 ;;
esac

echo "--- timings ---"
echo "$transcript" | grep -oE '(pull|run|web|build)=[0-9]+s' | tee "$OUT/timings.txt"
exit "$fail"
