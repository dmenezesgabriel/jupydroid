#!/usr/bin/env bash
# The web-framework demo: streamlit, uvicorn, flask and gradio installed by a %pip cell and run by
# name from a terminal that was open while they installed, their printed URLs tapped into the
# browser, then the whole thing surviving a Space stop and relaunch.
#
#   ANDROID_SERIAL=TABLET_SERIAL scripts/jd107-web-frameworks-driver.sh
#
# TABLET ONLY (SM-X216B): the flow runs a `%pip` cell, which needs the arm64 rootfs; the
# x86_64 emulator falls back to FakeKernelGateway and proves nothing about the kernel.
#
# **The flow is not the oracle.** The terminal draws to a `Canvas`, so no Maestro assertion
# reads a character off it; every server log and verdict lands in a workspace file this
# driver reads back with `run-as`. The browser proof is the resumed activity plus a
# screencap taken by the driver - a flow cannot screenshot what another process draws.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

MODEL="$("$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B|SM-X216B) ;;
  *) echo "refused: this driver must run on the tablet (SM-X216B); this is '$MODEL'" >&2; exit 1 ;;
esac

OUT="$ROOT/evidence/jd107-web-frameworks"
WS="files/spaces/base/home/jupydroid"
mkdir -p "$OUT"
echo "=== JD-107: four frameworks in one Space, on $MODEL ==="

reset_notebooks

echo "--- setup: terminal first, the install cell, four backgrounded servers ---"
run_flow "$ROOT/.maestro/jd107-setup.yaml" "$OUT/setup"

set +e
read_ws() {
  "$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell \
    "run-as $APP sh -c 'test -f \"$WS/$1\" && cat \"$WS/$1\" || echo \"<absent>\"'" | tr -d '\r'
}
# Files land after a `sleep`/`tail` in the typed command, which waitForAnimationToEnd can
# outrace - it returns on the first quiet frame, not on the command finishing. Poll.
read_ws_polled() {
  local value=""
  for _ in $(seq 1 20); do
    value="$(read_ws "$1")"
    case "$value" in *"<absent>"*|"") sleep 3 ;; *) break ;; esac
  done
  echo "$value"
}

bound="$(read_ws_polled servers-bound.txt)"
echo "$bound" | tee "$OUT/servers-bound.txt"
fail=0
require_bound() {
  case "$bound" in *"$1"*) : ;; *) echo "FAIL: $2 never announced its bind: $bound"; fail=1 ;; esac
}
require_bound "Local URL: http://localhost:8501" "streamlit hello"
require_bound "Uvicorn running on" "uvicorn main:app"
require_bound "Running on http://127.0.0.1:5000" "flask run"
require_bound "Running on local URL" "gradio app.py"

echo "--- tapping each server's printed URL into the browser ---"
tap_and_verify() {
  local name="$1" url="$2" port="$3"
  local out="$OUT/tap-$name"
  run_flow "$ROOT/.maestro/jd107-tap-url.yaml" "$out" -e "URL=$url" -e "NAME=$name" || fail=1
  require_another_app_resumed "$out"
  "$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} exec-out screencap -p > "$out/$name-browser.png"
  # The URL the browser got is the same loopback the kernel sees - fetch it device-side.
  "$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell \
    "curl -s -o /dev/null -w '%{http_code}' http://127.0.0.1:$port/" | tr -d '\r' \
    > "$out/http-code.txt"
  echo "$name at $url -> http $(cat "$out/http-code.txt"), browser $(cat "$out/resumed-activity.txt")"
  # Foreground our task directly rather than KEYCODE_BACK: a Back the app consumes on the way
  # in closes the front document, and measured on the run that found it, the terminal doc was
  # the front one - the next tap then had no grid to paint on. `am start` has no such gesture.
  "$ADB" ${ANDROID_SERIAL:+-s "$ANDROID_SERIAL"} shell \
    "am start -n $APP/.MainActivity > /dev/null 2>&1"
  local package tries=0
  while package="$(resumed_package)" && [ "$package" != "$APP" ] && [ "$tries" -lt 10 ]; do
    sleep 1
    tries=$((tries + 1))
  done
  echo "resumed after am start: $package" | tee -a "$out/resumed-activity.txt"
  [ "$package" = "$APP" ] || { echo "expected $APP resumed after am start, got '$package'" >&2; exit 1; }
}

tap_and_verify streamlit "http://localhost:8501" 8501
tap_and_verify uvicorn "http://127.0.0.1:8000" 8000
tap_and_verify flask "http://127.0.0.1:5000" 5000
tap_and_verify gradio "http://127.0.0.1:7860" 7860

echo "--- kill (the app's force-stop - the row's Stop outlives api/shutdown under live servers), relaunch, names again ---"
run_flow "$ROOT/.maestro/jd107-relaunch.yaml" "$OUT/relaunch"
relaunch="$(read_ws_polled relaunch-check.txt)"
echo "$relaunch" | tee "$OUT/relaunch-check.txt"
for name in streamlit uvicorn flask gradio; do
  case "$relaunch" in *"/$name"*) : ;; *) echo "FAIL: $name no longer resolves by name"; fail=1 ;; esac
done
case "$relaunch" in *"Streamlit, version"*) : ;; *) echo "FAIL: streamlit broken after relaunch"; fail=1 ;; esac
case "$relaunch" in *"Flask"*) : ;; *) echo "FAIL: flask broken after relaunch"; fail=1 ;; esac
case "$relaunch" in *"uvicorn http 200"*) : ;; *) echo "FAIL: uvicorn did not rebind :8000"; fail=1 ;; esac

[ "$fail" -eq 0 ] && echo "PASS: all four frameworks installed, served, opened, and survived relaunch"
exit "$fail"
