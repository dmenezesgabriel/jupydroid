"""Tests for rotation-reads.sh - the turn a driver sets for a capture and puts back on exit.

The tablet's own turn is the user's (portrait, auto-rotate on, when it was read), so a driver that
turned auto-rotate off and left it off - or restored a remembered default instead of what it found -
changes the device of someone who also uses it.

    python3 -m unittest discover -s scripts -p '*_test.py'
"""

from __future__ import annotations

import os
import pathlib
import subprocess
import tempfile
import unittest

ROTATION_READS = pathlib.Path(__file__).parent / "rotation-reads.sh"

#: What `adb` answers a `settings get`, and a log of every call that writes or deletes.
FAKE_ADB = """#!/bin/sh
case "$*" in
  *"settings get system user_rotation"*) printf '%s\\r\\n' "$FAKE_USER_ROTATION" ;;
  *"settings get system accelerometer_rotation"*) printf '%s\\r\\n' "$FAKE_ACCELEROMETER_ROTATION" ;;
  *) echo "$*" >>"$FAKE_ADB_LOG" ;;
esac
"""


class FakeRotatedDevice:
    """A throwaway `adb` on PATH that holds a turn and logs what a driver writes to it."""

    def __init__(self, root: pathlib.Path, user_rotation: str, accelerometer_rotation: str) -> None:
        self.log = root / "adb.log"
        self.log.write_text("")
        adb = root / "adb"
        adb.write_text(FAKE_ADB)
        adb.chmod(0o755)
        self.env = {
            "PATH": f"{root}:{os.environ['PATH']}",
            "FAKE_USER_ROTATION": user_rotation,
            "FAKE_ACCELEROMETER_ROTATION": accelerometer_rotation,
            "FAKE_ADB_LOG": str(self.log),
        }

    def run(self, calls: str) -> list[str]:
        """The `adb` calls [calls] made, with `sleep` a no-op so a five-second settle costs nothing.

        `device_adb` is faked because the script under test reads it at source time, and it is what
        fills the `adb` array the script writes through: the fake is what must answer, never a
        device the host happens to have attached.
        """
        script = f'sleep() {{ :; }}; device_adb() {{ printf "adb\\n"; }}; . "{ROTATION_READS}"; {calls}'
        subprocess.run(["bash", "-c", script], env=self.env, check=True, capture_output=True, text=True)
        return self.log.read_text().splitlines()


class RotationReadsTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.root = pathlib.Path(self.tmp.name)

    def tearDown(self) -> None:
        self.tmp.cleanup()

    def test_it_turns_the_device_to_the_rotation_it_is_given(self) -> None:
        device = FakeRotatedDevice(self.root, user_rotation="0", accelerometer_rotation="1")

        self.assertEqual(
            [
                "shell settings put system accelerometer_rotation 0",
                "shell settings put system user_rotation 1",
            ],
            device.run("rotate_to 1"),
        )

    def test_restore_puts_back_the_two_values_it_read(self) -> None:
        device = FakeRotatedDevice(self.root, user_rotation="3", accelerometer_rotation="1")

        self.assertEqual(
            [
                "shell settings put system accelerometer_rotation 0",
                "shell settings put system user_rotation 1",
                "shell settings put system user_rotation 3",
                "shell settings put system accelerometer_rotation 1",
            ],
            device.run("rotate_to 1; restore_rotation"),
        )

    def test_a_second_turn_puts_back_the_first_read_not_the_intermediate(self) -> None:
        device = FakeRotatedDevice(self.root, user_rotation="3", accelerometer_rotation="1")

        self.assertEqual(
            ["shell settings put system user_rotation 3", "shell settings put system accelerometer_rotation 1"],
            device.run("rotate_to 1; rotate_to 0; restore_rotation")[4:],
        )

    def test_a_driver_that_never_rotated_writes_nothing(self) -> None:
        device = FakeRotatedDevice(self.root, user_rotation="0", accelerometer_rotation="1")

        self.assertEqual([], device.run("restore_rotation"))

    def test_a_setting_the_device_never_had_is_deleted_rather_than_written_as_null(self) -> None:
        device = FakeRotatedDevice(self.root, user_rotation="null", accelerometer_rotation="1")

        self.assertEqual(
            ["shell settings delete system user_rotation", "shell settings put system accelerometer_rotation 1"],
            device.run("rotate_to 1; restore_rotation")[2:],
        )


if __name__ == "__main__":
    unittest.main()
