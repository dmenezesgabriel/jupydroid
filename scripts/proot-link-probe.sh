#!/system/bin/sh
# shellcheck shell=ksh  # Android's /system/bin/sh is mksh, whose `local` the helper functions use
# What one proot variant leaves in a guest directory once a hard link is faked, as the adb shell
# user.
#
#   sh /data/local/tmp/pb/link-probe.sh <variant>
#
# Links one name, lists the directory, `cp -al`s it, then links 1200 files named __init__.py
# across 1200 directories - the shape a tool that hard links a tree entry by entry takes (uv
# installing wheels out of its cache, `cp -al`) - and counts the files the extension put behind
# them and where they sit. Prints the record `scripts/proot_link_probe.py` reads; `FAIL ...` on
# stderr and a non-zero exit when the guest never came up. The variants are directories under
# /data/local/tmp/pb/v, so the app's Spaces and sign-ins are never read or written.
# `scripts/proot-bench-setup.sh` pushes this file beside them.
#
# `PROOT_L2S_DIR` is named the way the app names it. A build that predates the variable ignores
# it, which is what lets one probe read both layouts: beside each member, and in the root's one
# directory.
set -u

B=/data/local/tmp/pb
# shellcheck source=scripts/reporting-helpers.sh
. "$B/reporting-helpers.sh"
V="$B/v/$1"
ROOT="$B/rootfs"
TMP="$B/tmp"
LOG="$TMP/link-probe.log"
WORK="$ROOT/tmp/link-probe"

# One reading the guest printed, by name; a variant that never reached it fails here.
reading() { # reading <key>
  line=$(grep "^$1=" "$LOG" 2>/dev/null | tail -1)
  [ -n "$line" ] || fail "the guest printed no $1; $LOG says: $(tail -3 "$LOG" 2>/dev/null)"
  echo "${line#*=}"
}

# The files the extension created behind the guest's names, all told and under the root's one dir.
l2s_files() { find "$1" -name '.l2s.*' 2>/dev/null | wc -l | tr -d ' '; }

rm -rf "$WORK" "$ROOT/.l2s"
mkdir -p "$WORK" "$TMP"
chmod 755 "$V/proot.static" "$V/proot-loader.so" 2>/dev/null

# shellcheck disable=SC2016 # the Space's shell expands these, not this one
PROOT_L2S_DIR="$ROOT/.l2s" PROOT_TMP_DIR="$TMP" PROOT_LOADER="$V/proot-loader.so" \
  "$V/proot.static" --link2symlink -0 -r "$ROOT" -b /dev -b /proc -w /tmp/link-probe \
  /bin/sh -c 'export PATH=/usr/bin:/bin:/usr/sbin:/sbin
    mkdir d && echo hi > d/f && ln d/f d/g || exit 1
    cp -al d d2 2>/dev/null; echo "cp_al_rc=$?"
    direct_rc=127
    direct_added=127
    if [ -d /.l2s ]; then
      before=$(ls -A /.l2s | wc -l | tr -d " ")
      ln "/.l2s/$(ls -A /.l2s | head -1)" /tmp/link-probe/direct 2>/dev/null; direct_rc=$?
      direct_added=$(( $(ls -A /.l2s | wc -l | tr -d " ") - before ))
    fi
    echo "direct_rc=$direct_rc"
    echo "direct_added=$direct_added"
    seq 1 1200 | sed "s/^/n/" | xargs mkdir -p || exit 1
    created=0
    for i in $(seq 1 1200); do
      echo x > "n$i/__init__.py" && ln "n$i/__init__.py" "n$i/linked" && created=$((created + 1))
    done
    echo "links_created=$created"
    echo "nlink=$(stat -c %h d/f)"
    echo "entries=$(ls -A d | wc -l | tr -d " ")"
    echo "noise=$(ls -A d | grep -c "^\.l2s\.") "' >"$LOG" 2>&1
status=$?
[ "$status" -eq 0 ] || fail "variant $1 exited $status; $LOG says: $(tail -3 "$LOG" 2>/dev/null)"

echo "LN_ENTRIES $(reading entries)"
echo "LN_NOISE $(reading noise)"
echo "CP_AL_RC $(reading cp_al_rc)"
echo "DIRECT_RC $(reading direct_rc)"
echo "DIRECT_ADDED $(reading direct_added)"
echo "LINKS_CREATED $(reading links_created)"
echo "LINKS_TOTAL 1200"
echo "L2S_FILES $(( $(l2s_files "$ROOT/.l2s") + $(l2s_files "$WORK") ))"
echo "L2S_ROOT_FILES $(l2s_files "$ROOT/.l2s")"
echo "NLINK $(reading nlink)"
echo "END"

# Leave the device as found: the scratch tree and the directory this variant's links made.
rm -rf "$WORK" "$ROOT/.l2s"
exit 0
