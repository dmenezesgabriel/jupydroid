#!/usr/bin/env bash
# Reaching for Settings again over an open document promotes the one Settings tab instead of
# opening a second: a notebook, Settings over it, a second notebook over that, and the rail's gear
# again - one node named "Tab: Settings", its own rows on screen, the document's cell source gone.
# The strip keeps that tab where it first took either way, a promotion being `activateById`'s and
# never a re-open (app/src/main/java/com/jupydroid/app/MainAreaTabs.kt, `orderedAsOpened`) - which
# is why the step that tells the fix from the bug is the fourth: two Backs land on the *first*
# notebook only when Settings is one entry, and on a buried Settings when it was pushed twice.
#
# TWO PANES: the gear is the activity rail's foot, and only a two-pane window has the rail.
# Pinned to landscape, which is two panes on SM-X216B; every setting written is put back from what
# it read first, on the way out.
#
# It installs the build it tests (`fresh_install`), and every step that changes the screen leaves
# both its frame and the window's hierarchy in the evidence - one dump at the end describes a screen
# no earlier step claims.
#
# Runs no cell, so an emulator at >=840dp would be evidence; the tablet is where it runs.
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"

# shellcheck source=scripts/java-home.sh
. "$ROOT/scripts/java-home.sh"   # maestro is a JVM tool and needs JAVA_HOME too
# shellcheck source=scripts/maestro-run.sh
. "$ROOT/scripts/maestro-run.sh"
# shellcheck source=scripts/rotation-reads.sh
. "$ROOT/scripts/rotation-reads.sh"   # sets "adb" for the reads and the writes below

OUT="$ROOT/evidence/settings-tab-promoted"

# What the device is set to before anything here touches it, put back on the way out - read, never
# remembered: the tablet is the user's own and its rotation is theirs.
setting() { "${adb[@]}" shell settings get system "$1" | tr -d '\r'; }
SAVED_USER_ROTATION="$(setting user_rotation)"
SAVED_ACCELEROMETER_ROTATION="$(setting accelerometer_rotation)"
SAVED_FONT_SCALE="$(setting font_scale)"
restore_setting() { # restore_setting <name> <value as read>
  case "$2" in
    null | "") return 0 ;;
  esac
  "${adb[@]}" shell settings put system "$1" "$2"
}
restore_device() {
  restore_setting user_rotation "$SAVED_USER_ROTATION"
  restore_setting accelerometer_rotation "$SAVED_ACCELEROMETER_ROTATION"
  restore_setting font_scale "$SAVED_FONT_SCALE"
}
trap restore_device EXIT

rotate_to 1
WIDTH_DP="$(window_width_dp)"
if [ "$WIDTH_DP" -lt 840 ]; then
  echo "skipped: the gear needs two panes and the window is ${WIDTH_DP}dp"
  exit 1
fi
echo "=== one Settings tab over a document, at ${WIDTH_DP}dp ==="

fresh_install "$OUT/00-fresh-install"
reset_notebooks
seed_notebook "$ROOT/.maestro/fixtures/tabs-first.ipynb" "tabs-first"
seed_notebook "$ROOT/.maestro/fixtures/tabs-second.ipynb" "tabs-second"

# One flow per step, so each step's frame has the window's own hierarchy beside it: a dump taken only
# after the last step describes a screen no earlier step claims.
run_step() { # run_step <step-suffix> <evidence-subdir>
  run_flow "$ROOT/.maestro/settings-tab-promoted-$1.yaml" "$OUT/$2" || exit 1
  dump_named_bounds "$OUT/$2" >/dev/null
}

# The strip, and what the scene draws, read off a step's dump. Two nodes named "Tab: Settings" is the
# duplicate this driver exists for; Settings' own rows on screen, with the document's cell source
# gone, is the promotion - `selected` is not usable here, this platform reports every tab with
# `selected="false"`.
read_strip() { # read_strip <step-dir>
  python3 -I - "$1/window.xml" <<'PY'
import re
import sys

xml = open(sys.argv[1], encoding="utf-8").read()
tabs = re.findall(r'content-desc="Tab: ([^"]*)"[^>]*bounds="\[(\d+),', xml)
order = [title for title, _ in sorted(tabs, key=lambda tab: int(tab[1]))]
settings = [node for node in re.findall(r"<node [^>]*>", xml) if 'content-desc="Tab: Settings"' in node]
print("strip, left to right:", ", ".join(order))
print("Settings tabs:", len(settings))
print("Settings' own rows drawn:", "Theme" in xml)
print("the document beneath drawn:", "tab_marker_second" in xml)
if len(settings) != 1:
    sys.exit(f"expected one Settings tab, found {len(settings)} in {order}")
if "Theme" not in xml:
    sys.exit("expected Settings' rows on screen, and Theme is not there")
if "tab_marker_second" in xml:
    sys.exit("expected the document covered, and its cell source is on screen")
PY
}

# Two Backs from the promoted Settings: the second lands on the first notebook only when Settings is
# one entry. A second, buried Settings would draw its own rows here instead.
read_first_notebook() { # read_first_notebook <step-dir>
  python3 -I - "$1/window.xml" <<'PY'
import sys

xml = open(sys.argv[1], encoding="utf-8").read()
if 'content-desc="Tab: tabs-first.ipynb"' not in xml:
    sys.exit("expected the first notebook in front after two Backs, and its tab is not there")
if "Theme" in xml:
    sys.exit("expected Settings gone after two Backs, and its rows are on screen - a second, buried Settings")
if "Close tab: Settings" in xml:
    sys.exit("expected no Settings tab after two Backs, and one is still in the strip")
print("two Backs: the first notebook in front, one Settings tab the promotion removed")
PY
}

run_step step1-over-a-notebook 01-over-a-notebook
run_step step2-second-notebook 02-second-notebook
run_step step3-gear-again 03-gear-again
read_strip "$OUT/03-gear-again"
run_step step4-back-twice 04-back-twice
read_first_notebook "$OUT/04-back-twice"
echo "one Settings tab, in front of the document it was reached from, and two Backs reach the first"

