#!/usr/bin/env bash
# The demo of a rootfs upgrade reaching a Space: the APK is installed over the one on the tablet, base
# re-extracts because its stamp is older than `BaseSpaceInstaller.BUNDLED_ROOTFS_VERSION`, a cell
# prints the busybox, OpenSSL, zlib, certifi, jupyter_server and tornado versions the image now
# carries, `%pip install tabulate` succeeds over HTTPS, after a kill the relaunch prints the same
# versions, and a terminal still starts with the source-built busybox answering.
#
#   nice -n 10 timeout 2400 scripts/rootfs-advisories-demo-driver.sh
#
# Build first: tools/rootfs/stage-app-artifacts.sh arm64-v8a, then ./gradlew :app:assembleDebug.
# Upgrades in place (`adb install -r`), so the app's data, and every sign-in in it, stays.
#
# Exits non-zero if a flow fails; if base's stamp already reads the bundled version, since then no
# re-extract would happen; and unless the stamp reads the bundled version after the first launch.
#
# TABLET ONLY (SM-X216B): only arm64 ships a rootfs. Needs the tablet online: pip downloads.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"

EVIDENCE="$ROOT/evidence/rootfs-advisories-demo/demo"
FLOWS="$ROOT/.maestro/rootfs-advisories-demo"
APK="$ROOT/app/build/outputs/apk/debug/app-debug.apk"
CAPTURES="$EVIDENCE/captures.txt"
VERSIONS_FIXTURE="$ROOT/.maestro/fixtures/rootfs-advisories-versions.ipynb"
STAMP="files/spaces/base/.jupydroid/rootfs-version"
# `%pip` runs under the default kernel, which is the gnu payload's interpreter (ADR-0166), so its
# user base is pkgs-gnu's while the terminal's bare pip writes pkgs' (ADR-0192).
SITE_PACKAGES="files/spaces/base/pkgs/lib/python3.12/site-packages"
SITE_PACKAGES_GNU="files/spaces/base/pkgs-gnu/lib/python3.12/site-packages"
BUNDLED="$(grep -oP 'BUNDLED_ROOTFS_VERSION = \K[0-9]+' \
  "$ROOT/app/src/main/java/com/jupydroid/app/data/space/BaseSpaceInstaller.kt")"

mapfile -t DEVICE_ADB < <(device_adb)

fail() { echo "$1" >&2; exit 1; }

in_app() { "${DEVICE_ADB[@]}" shell "run-as $APP sh -c '$1'" | tr -d '\r'; }

capture() { # capture <label> <command...>
  # A capture records what was there, absence included, so a non-zero status is written, not fatal.
  local label="$1"
  shift
  { echo "# $label"; "$@" || echo "(exit $?)"; echo; } >>"$CAPTURES"
}

# The tree the frame draws alongside it, per docs/architecture/cross-cutting.md §8.6: a screenshot
# shows what a person sees, the dump names what a screen reader would.
capture_hierarchy() { # capture_hierarchy <evidence directory>
  local out="$1"
  mkdir -p "$out"
  "${DEVICE_ADB[@]}" shell uiautomator dump /sdcard/rootfs-hierarchy.xml >/dev/null 2>&1 || true
  "${DEVICE_ADB[@]}" pull /sdcard/rootfs-hierarchy.xml "$out/hierarchy.xml" >/dev/null 2>&1 || true
  "${DEVICE_ADB[@]}" shell rm -f /sdcard/rootfs-hierarchy.xml >/dev/null 2>&1 || true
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
BEFORE="$(in_app "cat $STAMP 2>/dev/null" || true)"
capture "base's rootfs stamp before the upgrade" echo "$BEFORE"
[ "$BEFORE" != "$BUNDLED" ] || fail "base's stamp already reads $BUNDLED: install an older build first"

"${DEVICE_ADB[@]}" shell am force-stop "$APP"
"${DEVICE_ADB[@]}" install --no-incremental -r "$APK" 2>&1 | tr -d '\r' >"$EVIDENCE/install.txt"
# A tabulate left by an earlier run turns pip's answer into "Requirement already satisfied".
in_app "rm -rf $SITE_PACKAGES/tabulate $SITE_PACKAGES/tabulate-*.dist-info"
in_app "rm -rf $SITE_PACKAGES_GNU/tabulate $SITE_PACKAGES_GNU/tabulate-*.dist-info"
reset_notebooks
seed_notebook "$VERSIONS_FIXTURE" "Versions"
seed_notebook "$ROOT/.maestro/fixtures/python-environments-in-a-space-pip.ipynb" "Pip"

run_flow "$FLOWS-part1-versions-and-pip.yaml" "$EVIDENCE/versions-and-pip" || fail "part 1 failed"
capture_hierarchy "$EVIDENCE/versions-and-pip"
AFTER="$(in_app "cat $STAMP")"
capture "base's rootfs stamp after the first launch" echo "$AFTER"
capture "where %pip put tabulate: the kernel's gnu user base" in_app "ls -d $SITE_PACKAGES_GNU/tabulate"
[ "$AFTER" = "$BUNDLED" ] || fail "base's stamp reads '$AFTER' after the upgrade, not $BUNDLED"

# Re-seeded so the relaunch starts with no output saved by the first part.
seed_notebook "$VERSIONS_FIXTURE" "Versions"
run_flow "$FLOWS-part2-relaunched.yaml" "$EVIDENCE/relaunched" || fail "part 2 failed"
capture_hierarchy "$EVIDENCE/relaunched"
capture "base's rootfs stamp after the relaunch" in_app "cat $STAMP"

run_flow "$FLOWS-part3-terminal.yaml" "$EVIDENCE/terminal" || fail "part 3 failed"
capture_hierarchy "$EVIDENCE/terminal"
capture "the source-built busybox's banner, written by the shell" in_app "cat $NOTEBOOK_DIR/busybox-version.txt"
capture "the apk package the shell's database names" in_app "cat $NOTEBOOK_DIR/busybox-apk.txt"
capture "the applets' read of the root" in_app "cat $NOTEBOOK_DIR/busybox-ls.txt"
# Zero, not one: the source-built binary replaces the package's own one last, and check_suid() is
# what would kill every applet under the app's seccomp filter. Dots rather than spaces so the
# pattern needs no quoting inside the run-as shell.
capture "the shipped busybox's check_suid fingerprint" in_app \
  "grep -ac must.be.suid.to.work.properly files/spaces/base/bin/busybox || true"

wait_for_workspace_text busybox-version.txt "BusyBox v1.37.0" 30 ||
  fail "the terminal did not answer with the source-built BusyBox v1.37.0 banner"
wait_for_workspace_text busybox-apk.txt "busybox-1.37.0-r31" 30 ||
  fail "the image's apk database does not name busybox-1.37.0-r31"
wait_for_workspace_text busybox-ls.txt "applets-ok" 30 ||
  fail "the shell's applets did not read the root"
[ "$(in_app "grep -ac must.be.suid.to.work.properly files/spaces/base/bin/busybox" || true)" = "0" ] ||
  fail "files/spaces/base/bin/busybox carries check_suid(), so its applets die of SIGSYS in the app"

echo "base re-extracted ($BEFORE -> $AFTER), printed its fixed versions twice, pip installed over HTTPS," \
  "and a terminal still answers with the source-built busybox"
