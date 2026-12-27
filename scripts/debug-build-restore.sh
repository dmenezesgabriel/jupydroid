# shellcheck shell=bash
# shellcheck disable=SC2154 # "adb" and "APP" are the caller's: its device's adb array, and the package
# Sourced by the drivers that install a release build over the tree's own. Not executable on its own.
#
# **A failed restore is a failure of the run, not a line in a log.** A driver whose teardown leaves
# the release build installed leaves the tablet - the verification device - on a build `run-as`
# cannot reach, so every seeding driver after it fails with "unknown package" and nothing says why.
# The check is both halves: the install's own status, and the package reporting `DEBUGGABLE` again,
# since an install that "succeeds" over another signature's package does not replace it.
#
#   . "$ROOT/scripts/debug-build-restore.sh"
#   trap restore EXIT          # the caller ends its trap with `exit $status`, raised by this
#   restore_debug_build "$DEBUG_APK" "$OUT/install.txt" || status=1

# Installs [apk] over whatever is on the device and requires the package to be debuggable again.
# The command and the install's own output go to [log]; an error goes to stderr and returns 1.
restore_debug_build() { # restore_debug_build <apk> <log>
  local apk="$1" log="$2" status=0
  {
    echo
    echo "\$ adb install --no-incremental -r $apk     # the tree's own build, back again"
    "${adb[@]}" install --no-incremental -r "$apk"
  } >>"$log" 2>&1 || status=1
  if [ "$status" -ne 0 ]; then
    echo "could not put the debug build back: 'adb install --no-incremental -r $apk' failed, so the tablet is left on the release build (expected $APP installed and debuggable)" >&2
    return 1
  fi
  if ! "${adb[@]}" shell dumpsys package "$APP" | grep -q ' DEBUGGABLE'; then
    echo "$APP reports no DEBUGGABLE flag after 'adb install --no-incremental -r $apk'; expected the tree's own debug build, which does (the tablet is left on whatever was installed)" >&2
    return 1
  fi
  return 0
}
