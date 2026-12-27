"""Tests for debug-build-restore.sh - the tree's own build put back after a release was installed.

A driver that installs a release APK over the debug one and then fails to put the debug build
back leaves the tablet's verification device on a build `run-as` cannot reach, so every seeding
driver after it fails with "unknown package" and the reason is nowhere in the log. The restore has
to be a check, not a message.

    python3 -m unittest discover -s scripts -p '*_test.py'
"""

from __future__ import annotations

import os
import pathlib
import subprocess
import tempfile
import unittest

DEBUG_BUILD_RESTORE = pathlib.Path(__file__).parent / "debug-build-restore.sh"

#: What `adb` does for one restore: the install exits with `FAKE_INSTALL_STATUS`, and `dumpsys
#: package` reports `DEBUGGABLE` unless `FAKE_DEBUGGABLE` is 0. Every call is logged.
FAKE_ADB = """#!/bin/sh
echo "$*" >>"$FAKE_ADB_LOG"
case "$*" in
  *"dumpsys package"*)
    [ "$FAKE_DEBUGGABLE" = 1 ] && echo "      pkgFlags=[ DEBUGGABLE HAS_CODE ]"
    ;;
  *install*)
    exit "$FAKE_INSTALL_STATUS"
    ;;
esac
exit 0
"""

APP = "com.jupydroid.app"


class FakeAdbDevice:
    """A throwaway `adb` on PATH that answers an install with a status and a package listing."""

    def __init__(self, root: pathlib.Path, install_status: int = 0, debuggable: bool = True) -> None:
        self.log = root / "adb.log"
        self.log.write_text("")
        self.install_log = root / "install.txt"
        self.install_log.write_text("")
        adb = root / "adb"
        adb.write_text(FAKE_ADB)
        adb.chmod(0o755)
        self.env = {
            "PATH": f"{root}:{os.environ['PATH']}",
            "FAKE_ADB_LOG": str(self.log),
            "FAKE_INSTALL_STATUS": str(install_status),
            "FAKE_DEBUGGABLE": "1" if debuggable else "0",
        }
        self.apk = root / "app-debug.apk"
        self.apk.write_text("")

    def run(self) -> subprocess.CompletedProcess[str]:
        """`restore_debug_build` with `adb` bound to the fake, as each driver binds its own device."""
        script = (
            f'adb=(adb); APP="{APP}"; . "{DEBUG_BUILD_RESTORE}"; restore_debug_build "{self.apk}" "{self.install_log}"'
        )
        return subprocess.run(["bash", "-c", script], env=self.env, capture_output=True, text=True)

    def install_calls(self) -> list[str]:
        """Every `adb` call the restore made, in order."""
        return self.log.read_text().splitlines()


class DebugBuildRestoreTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.root = pathlib.Path(self.tmp.name)

    def tearDown(self) -> None:
        self.tmp.cleanup()

    def test_a_restored_debug_build_succeeds_and_is_written_to_the_log(self) -> None:
        device = FakeAdbDevice(self.root)
        result = device.run()
        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(
            ["install --no-incremental -r " + str(device.apk), "shell dumpsys package " + APP], device.install_calls()
        )
        self.assertIn("$ adb install --no-incremental -r " + str(device.apk), device.install_log.read_text())

    def test_an_install_that_fails_is_an_error_naming_the_apk(self) -> None:
        device = FakeAdbDevice(self.root, install_status=1)
        result = device.run()
        self.assertNotEqual(0, result.returncode, "a failed install must not read as the build restored")
        self.assertIn(str(device.apk), result.stderr)

    def test_an_install_that_leaves_a_non_debuggable_package_is_an_error(self) -> None:
        device = FakeAdbDevice(self.root, debuggable=False)
        result = device.run()
        self.assertNotEqual(0, result.returncode, "a release build left installed must not read as restored")
        self.assertIn(str(device.apk), result.stderr)


if __name__ == "__main__":
    unittest.main()
