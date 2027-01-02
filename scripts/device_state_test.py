"""Tests for device-state.sh - the device state every driver reads and puts back.

A driver that turns the tablet, disables auto-rotate or scales the font must put back what it
read, not a remembered default. Those helpers were copied into dozens of scripts; one copy means
one behaviour and one place to change it.

    python3 -m unittest discover -s scripts -p '*_test.py'
"""

from __future__ import annotations

import os
import pathlib
import subprocess
import tempfile
import unittest

DEVICE_STATE = pathlib.Path(__file__).parent / "device-state.sh"

FAKE_ADB = """#!/bin/sh
case "$*" in
  *"settings get system user_rotation"*) printf '%s\\r\\n' "$FAKE_USER_ROTATION" ;;
  *"settings get system accelerometer_rotation"*) printf '%s\\r\\n' "$FAKE_ACCELEROMETER_ROTATION" ;;
  *"settings get system font_scale"*) printf '%s\\r\\n' "$FAKE_FONT_SCALE" ;;
  *"run-as com.example.app sh -c 'cat files/spaces/space-1/home/jupydroid/envs.txt'"*)
    printf '%s\\r\\n' "$FAKE_THESIS_FILE"
    ;;
  *) echo "$*" >>"$FAKE_ADB_LOG" ;;
esac
"""


class FakeDevice:
    """A throwaway `adb` on PATH that holds the settings and logs what a driver writes."""

    def __init__(
        self,
        root: pathlib.Path,
        *,
        user_rotation: str = "0",
        accelerometer_rotation: str = "1",
        font_scale: str = "1.0",
        thesis_file: str = "",
    ) -> None:
        self.log = root / "adb.log"
        self.log.write_text("")
        adb = root / "adb"
        adb.write_text(FAKE_ADB)
        adb.chmod(0o755)
        self.env = {
            "PATH": f"{root}:{os.environ['PATH']}",
            "FAKE_USER_ROTATION": user_rotation,
            "FAKE_ACCELEROMETER_ROTATION": accelerometer_rotation,
            "FAKE_FONT_SCALE": font_scale,
            "FAKE_THESIS_FILE": thesis_file,
            "FAKE_ADB_LOG": str(self.log),
        }

    def run(self, calls: str) -> subprocess.CompletedProcess[str]:
        """Run [calls] with the shared helpers sourced and `sleep` a no-op recording its argument."""
        script = f"""
set -euo pipefail
sleep() {{ echo "sleep $1" >>"$FAKE_ADB_LOG"; }}
reset_notebooks() {{ echo "reset_notebooks" >>"$FAKE_ADB_LOG"; }}
APP=com.example.app
THESIS_HOME=files/spaces/space-1/home/jupydroid
ADB=adb
. "{DEVICE_STATE}"
{calls}
"""
        return subprocess.run(["bash", "-c", script], env=self.env, capture_output=True, text=True)

    def invocations(self) -> list[str]:
        return self.log.read_text().splitlines()


class DeviceStateTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = pathlib.Path(self.tmp.name)

    def test_rotate_to_turns_the_device_and_waits_five_seconds_by_default(self) -> None:
        device = FakeDevice(self.root)

        result = device.run("rotate_to 1")

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(
            [
                "shell settings put system accelerometer_rotation 0",
                "shell settings put system user_rotation 1",
                "sleep 5",
            ],
            device.invocations(),
        )

    def test_rotate_to_accepts_a_driver_specific_settle_time(self) -> None:
        device = FakeDevice(self.root)

        result = device.run("rotate_to 0 3")

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual("sleep 3", device.invocations()[-1])

    def test_rotate_through_landscape_forces_a_turn_before_the_target(self) -> None:
        device = FakeDevice(self.root)

        result = device.run("rotate_through_landscape 0")

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(
            [
                "shell settings put system accelerometer_rotation 0",
                "shell settings put system user_rotation 1",
                "sleep 2",
                "shell settings put system user_rotation 0",
                "sleep 5",
            ],
            device.invocations(),
        )

    def test_restore_rotation_puts_back_what_it_read_and_leaves_null_deleted(self) -> None:
        device = FakeDevice(self.root, user_rotation="null", accelerometer_rotation="1")

        result = device.run("rotate_to 1; restore_rotation")

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(
            [
                "shell settings put system accelerometer_rotation 0",
                "shell settings put system user_rotation 1",
                "sleep 5",
                "shell settings delete system user_rotation",
                "shell settings put system accelerometer_rotation 1",
            ],
            device.invocations(),
        )

    def test_read_device_setting_returns_the_value_without_carriage_returns(self) -> None:
        device = FakeDevice(self.root, font_scale="1.3")

        result = device.run("read_device_setting font_scale")

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual("1.3\n", result.stdout)

    def test_restore_device_puts_back_rotation_and_font_scale_that_were_read(self) -> None:
        device = FakeDevice(self.root, user_rotation="3", accelerometer_rotation="0", font_scale="1.3")

        result = device.run("save_device_settings; restore_device")

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(
            [
                "shell settings put system user_rotation 3",
                "shell settings put system accelerometer_rotation 0",
                "shell settings put system font_scale 1.3",
            ],
            device.invocations(),
        )

    def test_restore_device_skips_a_setting_that_was_never_saved(self) -> None:
        device = FakeDevice(self.root)

        result = device.run("restore_device")

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual([], device.invocations())

    def test_a_setting_read_as_empty_is_not_written(self) -> None:
        device = FakeDevice(self.root, user_rotation="")

        result = device.run('restore_device_setting user_rotation ""')

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual([], device.invocations())

    def test_key_sends_the_key_event_and_waits_one_second(self) -> None:
        device = FakeDevice(self.root)

        result = device.run("key KEYCODE_BACK")

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(["shell input keyevent KEYCODE_BACK", "sleep 1"], device.invocations())

    def test_expect_line_finds_a_fixed_line_in_the_thesis_home_file(self) -> None:
        device = FakeDevice(self.root, thesis_file="stats-rc=0")

        result = device.run("expect_line envs.txt stats-rc=0")

        self.assertEqual(0, result.returncode, result.stderr)

    def test_expect_line_fails_and_names_the_text_when_it_is_absent(self) -> None:
        device = FakeDevice(self.root, thesis_file="stats-rc=1")

        result = device.run("expect_line envs.txt stats-rc=0")

        self.assertNotEqual(0, result.returncode)
        self.assertIn("expected 'stats-rc=0' in envs.txt", result.stderr)

    def test_cold_start_resets_the_workspace(self) -> None:
        device = FakeDevice(self.root)

        result = device.run("cold_start")

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(["reset_notebooks"], device.invocations())


if __name__ == "__main__":
    unittest.main()
