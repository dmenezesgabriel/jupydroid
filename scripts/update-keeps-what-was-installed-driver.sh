#!/usr/bin/env bash
# An image replacement keeps the software a Space's user installed: this driver builds the tree's
# own APK, then the same tree with one stamp higher, installs both in order over the tablet, and
# reads back the three answers and the Chat's own reply with nothing reinstalled
# (`BaseSpaceInstaller.replaceImage`, `ApkWorldRecord`, `ApkWorldRestore`; ADR-0125, ADR-0231).
#
#   devjob timeout 5400 scripts/update-keeps-what-was-installed-driver.sh
#
# The payload is byte-identical between the two builds, because the rule changes no shipped byte:
# the one difference on the device is the stamp, so the Space's own extract is the only thing that
# can explain a changed answer. The tree's `BUNDLED_ROOTFS_VERSION` is edited in place and restored
# on exit whatever happens, and the driver refuses to end with it changed.
#
# A Chat needs opencode signed in and a model that answers. Both are the operator's own: the
# credential is copied into the Space's home as `opencode auth login` leaves it
# (`$OPENCODE_AUTH_JSON`, default `~/.local/share/opencode/auth.json`), and the model line is
# written beside it in the Space's `opencode.jsonc` (`$OPENCODE_MODEL`), which the app never
# overwrites once a Space has its own config. Both are removed on exit and written into no evidence.
#
# The before/after state the demo needs is a fresh install of the tree's build, both harnesses
# installed through Space Settings, `jq` added through the Space's terminal, and only then the
# second build installed over it.
#
# TABLET ONLY (SM-X216B): the harnesses, apk and the Chat run inside the Space's real proot shell,
# which only arm64 ships a rootfs for. Needs the tablet online: two harness downloads, apk add and
# a model answer.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"
# shellcheck source=scripts/rotation-reads.sh
. "$ROOT/scripts/rotation-reads.sh"
# shellcheck source=scripts/space-server.sh
. "$ROOT/scripts/space-server.sh"
# shellcheck source=scripts/chat-reads.sh
. "$ROOT/scripts/chat-reads.sh"

EVIDENCE="$ROOT/evidence/jd-163-t6/demo"
FLOWS="$ROOT/.maestro/update-keeps-what-was-installed"
CONSTANT_FILE="$ROOT/app/src/main/java/com/jupydroid/app/data/space/BaseSpaceInstaller.kt"
APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
WORK="$ROOT/build/jd163"
BEFORE_APK="$WORK/before.apk"
AFTER_APK="$WORK/after.apk"
AUTH_SOURCE="${OPENCODE_AUTH_JSON:-$HOME/.local/share/opencode/auth.json}"
# The provider's model line. The operator's OpenCode Console keys had expired when this demo ran
# (`opencode.log`, "This API key has expired"), so the model names the working provider; the item
# is about the harness surviving an update, not about which model answers.
OPENCODE_MODEL="${OPENCODE_MODEL:-openrouter/nvidia/nemotron-3.5-lightning:free}"
SPACE="files/spaces/base"
STAMP="$SPACE/.jupydroid/rootfs-version"
PENDING="$SPACE/.jupydroid/apk-restore-pending"
KEPT_SENTINEL="$SPACE/usr/local/share/kept-across-the-update.txt"
REPLACED_SENTINEL="$SPACE/usr/lib/replaced-by-the-update.txt"
AUTH="$NOTEBOOK_DIR/.local/share/opencode/auth.json"
MODEL_CONFIG="$NOTEBOOK_DIR/.config/opencode/opencode.jsonc"
CAPTURES="$EVIDENCE/captures.txt"

mapfile -t DEVICE_ADB < <(device_adb)

fail() { echo "$1" >&2; exit 1; }

in_app() { "${DEVICE_ADB[@]}" shell "run-as $APP sh -c '$1'" | tr -d '\r'; }

capture() { # capture <label> <command...>
  # A capture records what was there, absence included, so a non-zero status is written, not fatal.
  local label="$1"
  shift
  { echo "# $label"; "$@" || echo "(exit $?)"; echo; } >>"$CAPTURES"
}

# The tree beside the frame, per docs/architecture/cross-cutting.md §8.6: a screenshot shows what a
# person sees, the dump names what a screen reader would.
capture_hierarchy() { # capture_hierarchy <evidence directory>
  local out="$1"
  mkdir -p "$out"
  "${DEVICE_ADB[@]}" shell uiautomator dump /sdcard/update-keeps.xml >/dev/null 2>&1 || true
  "${DEVICE_ADB[@]}" pull /sdcard/update-keeps.xml "$out/hierarchy.xml" >/dev/null 2>&1 || true
  "${DEVICE_ADB[@]}" shell rm -f /sdcard/update-keeps.xml >/dev/null 2>&1 || true
}

bundled_version() {
  grep -oP 'BUNDLED_ROOTFS_VERSION = \K[0-9]+' "$CONSTANT_FILE"
}

set_bundled_version() { # set_bundled_version <n>
  sed -i -E "s/(BUNDLED_ROOTFS_VERSION = )[0-9]+/\1$1/" "$CONSTANT_FILE"
}

restore_constant() {
  git -C "$ROOT" checkout -- "$CONSTANT_FILE"
}

build_apk() { # build_apk <destination>
  local log
  log="$EVIDENCE/gradle-$(basename "$1" .apk).log"
  ( cd "$ROOT" && ./gradlew :app:assembleDebug ) >"$log" 2>&1 ||
    fail "assembleDebug failed: $log"
  cp "$APK" "$1"
}

remove_auth() {
  [ -n "${DEVICE_ADB[*]:-}" ] || return 0
  in_app "rm -f $AUTH $MODEL_CONFIG" || true
}

cleanup() {
  restore_rotation
  restore_constant
  remove_auth
  "${DEVICE_ADB[@]}" shell am force-stop "$APP" || true
}
trap cleanup EXIT

push_auth() {
  [ -f "$AUTH_SOURCE" ] ||
    fail "no opencode credential at $AUTH_SOURCE: sign in on the host, or set OPENCODE_AUTH_JSON"
  local payload model
  payload="$(base64 -w0 "$AUTH_SOURCE")"
  model="$(printf '{"model":"%s"}\n' "$OPENCODE_MODEL" | base64 -w0)"
  "${DEVICE_ADB[@]}" shell "run-as $APP mkdir -p \"$(dirname "$AUTH")\""
  "${DEVICE_ADB[@]}" shell "run-as $APP sh -c 'echo $payload | base64 -d > \"$AUTH\"'"
  "${DEVICE_ADB[@]}" shell "run-as $APP sh -c 'echo $model | base64 -d > \"$MODEL_CONFIG\"'"
  in_app "test -s $AUTH" || fail "the credential did not land at $AUTH"
  in_app "test -s $MODEL_CONFIG" || fail "the model line did not land at $MODEL_CONFIG"
}

pending_names() {
  in_app "cat $PENDING" 2>/dev/null || true
}

restore_logged() {
  "${DEVICE_ADB[@]}" logcat -d -s JupydroidSpace | tr -d '\r' | grep -qF 'apk restore finished'
}

# Polls the Space's own record until apk is done with every name, keeping a timeline of what was
# still owed, so the evidence says how long the server carried a restore it did not wait for.
wait_for_restore() { # wait_for_restore <seconds>
  local deadline=$((SECONDS + $1)) started=$SECONDS
  : >"$EVIDENCE/restore-timeline.txt"
  while [ "$SECONDS" -lt "$deadline" ]; do
    printf '%s pending: %s\n' "$(date +%H:%M:%S)" "$(pending_names | tr '\n' ' ')" \
      >>"$EVIDENCE/restore-timeline.txt"
    if restore_logged && ! in_app "test -e $PENDING"; then
      echo "the restore finished $((SECONDS - started)) s after the Space started"
      return 0
    fi
    sleep 5
  done
  echo "still owed after $1 s: $(pending_names | tr '\n' ' ')" >&2
  return 1
}

workspace_file() { # workspace_file <name in the Space's home>
  in_app "cat \"$NOTEBOOK_DIR/$1\"" 2>/dev/null || true
}

require_answer() { # require_answer <file> <needle> <label>
  wait_for_workspace_text "$1" "$2" 120 || fail "$1 never held '$2' ($3)"
  workspace_file "$1" >"$EVIDENCE/$1"
  printf '%s: %s\n' "$3" "$(sed -n '1p' "$EVIDENCE/$1")"
}

require_constant_clean() {
  git -C "$ROOT" diff --quiet -- "$CONSTANT_FILE" ||
    fail "$CONSTANT_FILE still differs from HEAD: the build's stamp is not the tree's"
}

require_same_answer() { # require_same_answer <before> <after> <label>
  local before after
  before="$(workspace_file "$1" | sed -n '1p')"
  after="$(workspace_file "$2" | sed -n '1p')"
  [ -n "$after" ] || fail "$3 is empty after the update"
  [ "$before" = "$after" ] || fail "$3 changed across the update: '$before' -> '$after'"
  printf '%s: %s\n' "$3" "$after"
}

MODEL="$("${DEVICE_ADB[@]}" shell getprop ro.product.model | tr -d '\r')"
case "$MODEL" in
  SM_X216B|SM-X216B) ;;
  *) fail "refused: this driver must run on the tablet (SM-X216B); this is '$MODEL'" ;;
esac
[ -f "$AUTH_SOURCE" ] ||
  fail "no opencode credential at $AUTH_SOURCE: sign in on the host, or set OPENCODE_AUTH_JSON"
git -C "$ROOT" diff --quiet -- "$CONSTANT_FILE" ||
  fail "$CONSTANT_FILE has uncommitted changes; the driver would overwrite them"

mkdir -p "$EVIDENCE" "$WORK"
: >"$CAPTURES"

# The build the tablet runs today, then the same tree with the stamp one higher. The tree is put
# back before anything is installed, so a second build of HEAD can never masquerade as the update.
BEFORE_VERSION="$(bundled_version)"
build_apk "$BEFORE_APK"
set_bundled_version "$((BEFORE_VERSION + 1))"
AFTER_VERSION="$(bundled_version)"
build_apk "$AFTER_APK"
restore_constant
require_constant_clean
capture "the tree's bundled stamp" echo "$BEFORE_VERSION"
capture "the second build's bundled stamp" echo "$AFTER_VERSION"
[ "$(sha256sum <"$BEFORE_APK")" != "$(sha256sum <"$AFTER_APK")" ] ||
  fail "the two builds are one artifact: a cached build carries no newer stamp"

# Part 1: a fresh install of the tree's build, and the state a person sets up by hand - both
# harnesses through Space Settings, one package the image does not ship through the terminal.
"${DEVICE_ADB[@]}" uninstall "$APP" >/dev/null 2>&1 || true
"${DEVICE_ADB[@]}" shell bmgr autorestore false >/dev/null 2>&1 || true
"${DEVICE_ADB[@]}" install --no-incremental "$BEFORE_APK" | tr -d '\r' >"$EVIDENCE/install-before.txt" ||
  fail "the before build did not install: $EVIDENCE/install-before.txt"
"${DEVICE_ADB[@]}" shell bmgr autorestore true >/dev/null 2>&1 || true

reset_notebooks
rotate_to 1
run_flow "$FLOWS-part1-install-harnesses.yaml" "$EVIDENCE/harnesses" ||
  fail "the harness install failed"
capture_hierarchy "$EVIDENCE/harnesses"
push_auth
run_flow "$FLOWS-part2-terminal-adds-jq.yaml" "$EVIDENCE/before" ||
  fail "the terminal's own adds failed"
capture_hierarchy "$EVIDENCE/before"
require_answer jq-before.txt "jq-" "jq's version before the update"
require_answer opencode-before.txt "1." "opencode's version before the update"
require_answer claude-before.txt "claude-agent-acp" "claude-agent-acp before the update"
capture "the stamp before the update" in_app "cat $STAMP"
[ "$(in_app "cat $STAMP")" = "$BEFORE_VERSION" ] ||
  fail "the before build's stamp is $(in_app "cat $STAMP"), not $BEFORE_VERSION"
capture "the packages apk records, the image's own aside" in_app "cat $SPACE/etc/apk/world"
in_app "mkdir -p $SPACE/usr/local/share && echo kept > $KEPT_SENTINEL"
in_app "mkdir -p $SPACE/usr/lib && echo replaced > $REPLACED_SENTINEL"

# Part 2: the update, the start it makes an extract, and the restore it owes afterwards.
"${DEVICE_ADB[@]}" logcat -c
"${DEVICE_ADB[@]}" install --no-incremental -r "$AFTER_APK" | tr -d '\r' >"$EVIDENCE/install-after.txt" ||
  fail "the after build did not install over the first: $EVIDENCE/install-after.txt"
run_flow "$FLOWS-part3-start-after-update.yaml" "$EVIDENCE/after-start" ||
  fail "the Space did not start after the update"
capture_hierarchy "$EVIDENCE/after-start"
capture "the replacement's own record right after the Space started" in_app "cat $PENDING"
capture "the stamp right after the Space started" in_app "cat $STAMP"
[ "$(in_app "cat $STAMP")" = "$AFTER_VERSION" ] ||
  fail "the stamp reads $(in_app "cat $STAMP") after the update, not $AFTER_VERSION"
wait_for_restore 1200 || fail "the apk restore did not finish"
"${DEVICE_ADB[@]}" logcat -d -v threadtime >"$EVIDENCE/logcat-after-update.txt"
capture "what the restore logged" grep -F 'apk restore finished' "$EVIDENCE/logcat-after-update.txt"
in_app "test -e $PENDING" && fail "the record is still owed after a finished restore"
in_app "test -f $KEPT_SENTINEL" || fail "the Space's own usr/local did not survive the replacement"
if in_app "test -f $REPLACED_SENTINEL"; then
  fail "a file of the old image survived in usr/lib: the replacement did not happen"
fi
capture "the three answers the Space's own usr/local now holds" in_app "ls -l $SPACE/usr/local/bin"

# Part 3: the answers and the Chat, then a kill and the same three answers from the relaunch.
run_flow "$FLOWS-part4-checks.yaml" "$EVIDENCE/checks" || fail "the checks flow failed"
capture_hierarchy "$EVIDENCE/checks"
require_answer after-update-opencode.txt "1." "opencode's version after the update"
require_answer after-update-claude.txt "claude-agent-acp" "claude-agent-acp after the update"
require_answer after-update-jq.txt "jq-" "jq's version after the update"
require_same_answer opencode-before.txt after-update-opencode.txt "opencode's version"
require_same_answer claude-before.txt after-update-claude.txt "claude-agent-acp's path"
require_same_answer jq-before.txt after-update-jq.txt "jq's version"
require_chat_counted_to_40 "$EVIDENCE/checks"

"${DEVICE_ADB[@]}" logcat -c
"${DEVICE_ADB[@]}" shell am force-stop "$APP"
run_flow "$FLOWS-part5-relaunched.yaml" "$EVIDENCE/relaunched" ||
  fail "the relaunched flow failed"
capture_hierarchy "$EVIDENCE/relaunched"
require_answer relaunched-opencode.txt "1." "opencode's version after the relaunch"
require_answer relaunched-claude.txt "claude-agent-acp" "claude-agent-acp after the relaunch"
require_answer relaunched-jq.txt "jq-" "jq's version after the relaunch"
require_same_answer opencode-before.txt relaunched-opencode.txt "opencode's version after the relaunch"
require_same_answer claude-before.txt relaunched-claude.txt "claude-agent-acp after the relaunch"
require_same_answer jq-before.txt relaunched-jq.txt "jq's version after the relaunch"
"${DEVICE_ADB[@]}" logcat -d -v threadtime >"$EVIDENCE/logcat-after-relaunch.txt"
if grep -qF 'apk restore finished' "$EVIDENCE/logcat-after-relaunch.txt"; then
  fail "the relaunch re-added the packages: a finished restore is not owed again"
fi
pull_server_log "$EVIDENCE/relaunched/jupyter_server.log"

require_constant_clean
echo "an image replacement kept both harnesses and jq across a $BEFORE_VERSION -> $AFTER_VERSION bump"
