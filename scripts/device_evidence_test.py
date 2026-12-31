"""Tests for device-evidence.sh - the screen evidence every driver shares.

A driver captures the screen as a frame, the view tree, or both at one moment. Those operations
were copied into dozens of scripts with different names; one copy means one behaviour and one
place to change it.

    python3 -m unittest discover -s scripts -p '*_test.py'
"""

from __future__ import annotations

import os
import pathlib
import subprocess
import tempfile
import unittest

DEVICE_EVIDENCE = pathlib.Path(__file__).parent / "device-evidence.sh"


class DeviceEvidenceTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = pathlib.Path(self.tmp.name)
        self.log = self.root / "adb.log"
        self.device = self.root / "device"
        self.device.mkdir()

    def run_with_helpers(
        self,
        body: str,
        *,
        dump_status: int = 0,
        hierarchy: str = "<hierarchy/>",
        pull_failures: int = 0,
        extra_environment: dict[str, str] | None = None,
    ) -> subprocess.CompletedProcess[str]:
        env = {key: value for key, value in os.environ.items() if key not in {"ANDROID_SERIAL", "MAESTRO_DEVICE"}}
        env.update(
            {
                "ADB": "adb",
                "ADB_LOG": str(self.log),
                "FAKE_DEVICE": str(self.device),
                "FAKE_DUMP_STATUS": str(dump_status),
                "FAKE_HIERARCHY": hierarchy,
                "FAKE_PULL_FAILURES": str(pull_failures),
                **(extra_environment or {}),
            }
        )
        script = f"""
set -euo pipefail
adb() {{
  printf '%s\\n' "$*" >> "$ADB_LOG"
  if [ "$1" = "-s" ]; then shift 2; fi
  case "$1 $2" in
    "exec-out screencap")
      printf 'PNG-BYTES'
      ;;
    "shell uiautomator")
      [ "$FAKE_DUMP_STATUS" = 0 ] || return "$FAKE_DUMP_STATUS"
      printf '%s' "$FAKE_HIERARCHY" > "$FAKE_DEVICE/$(basename "$4")"
      ;;
    "pull "*)
      if [ "$FAKE_PULL_FAILURES" -gt 0 ]; then
        FAKE_PULL_FAILURES=$((FAKE_PULL_FAILURES - 1))
        return 1
      fi
      cp "$FAKE_DEVICE/$(basename "$2")" "$3"
      ;;
    "shell rm")
      rm -f "$FAKE_DEVICE/$(basename "$4")"
      ;;
    *)
      printf 'unexpected adb command: %s\\n' "$*" >&2
      return 64
      ;;
  esac
}}
. "{DEVICE_EVIDENCE}"
{body}
"""
        return subprocess.run(
            ["bash", "-c", script],
            env=env,
            capture_output=True,
            text=True,
        )

    def invocations(self) -> list[str]:
        if not self.log.exists():
            return []
        return self.log.read_text().splitlines()

    def test_dump_hierarchy_writes_the_tree_to_the_destination_and_cleans_up(self) -> None:
        destination = self.root / "nested" / "hierarchy.xml"

        result = self.run_with_helpers(f'dump_hierarchy "{destination}"')

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual("<hierarchy/>", destination.read_text())
        self.assertFalse((self.device / "device-evidence.xml").exists())
        self.assertEqual(
            [
                "shell uiautomator dump /sdcard/device-evidence.xml",
                f"pull /sdcard/device-evidence.xml {destination}",
                "shell rm -f /sdcard/device-evidence.xml",
            ],
            self.invocations(),
        )

    def test_capture_screenshot_writes_the_frame_and_creates_the_parent(self) -> None:
        destination = self.root / "nested" / "screen.png"

        result = self.run_with_helpers(f'capture_screenshot "{destination}"')

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual("PNG-BYTES", destination.read_text())
        self.assertEqual(["exec-out screencap -p"], self.invocations())

    def test_helpers_select_the_serial_from_android_serial(self) -> None:
        destination = self.root / "screen.png"

        result = self.run_with_helpers(
            f'capture_screenshot "{destination}"',
            extra_environment={"ANDROID_SERIAL": "serial-1"},
        )

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(["-s serial-1 exec-out screencap -p"], self.invocations())

    def test_helpers_select_the_serial_from_maestro_device(self) -> None:
        destination = self.root / "hierarchy.xml"

        result = self.run_with_helpers(
            f'dump_hierarchy "{destination}"',
            extra_environment={"MAESTRO_DEVICE": "tablet-1"},
        )

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(
            [
                "-s tablet-1 shell uiautomator dump /sdcard/device-evidence.xml",
                f"-s tablet-1 pull /sdcard/device-evidence.xml {destination}",
                "-s tablet-1 shell rm -f /sdcard/device-evidence.xml",
            ],
            self.invocations(),
        )

    def test_dump_hierarchy_retries_when_the_tree_cannot_be_pulled_yet(self) -> None:
        destination = self.root / "hierarchy.xml"

        result = self.run_with_helpers(
            f'dump_hierarchy "{destination}"',
            pull_failures=1,
        )

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual("<hierarchy/>", destination.read_text())
        self.assertEqual(
            [
                "shell uiautomator dump /sdcard/device-evidence.xml",
                f"pull /sdcard/device-evidence.xml {destination}",
                "shell uiautomator dump /sdcard/device-evidence.xml",
                f"pull /sdcard/device-evidence.xml {destination}",
                "shell rm -f /sdcard/device-evidence.xml",
            ],
            self.invocations(),
        )

    def test_dump_hierarchy_failure_writes_no_destination_and_still_cleans_up(self) -> None:
        destination = self.root / "nested" / "hierarchy.xml"

        result = self.run_with_helpers(
            f'dump_hierarchy "{destination}"',
            dump_status=7,
        )

        self.assertEqual(7, result.returncode)
        self.assertFalse(destination.exists())
        self.assertEqual(
            [
                "shell uiautomator dump /sdcard/device-evidence.xml",
                "shell rm -f /sdcard/device-evidence.xml",
            ],
            self.invocations(),
        )

    def test_capture_state_writes_the_frame_and_the_tree_from_one_moment(self) -> None:
        base = self.root / "nested" / "01-home"

        result = self.run_with_helpers(f'capture_state "{base}"')

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual("PNG-BYTES", (self.root / "nested" / "01-home.png").read_text())
        self.assertEqual("<hierarchy/>", (self.root / "nested" / "01-home.xml").read_text())
        self.assertEqual(
            [
                "exec-out screencap -p",
                "shell uiautomator dump /sdcard/device-evidence.xml",
                f"pull /sdcard/device-evidence.xml {self.root}/nested/01-home.xml",
                "shell rm -f /sdcard/device-evidence.xml",
            ],
            self.invocations(),
        )

    def test_capture_state_keeps_the_frame_when_the_hierarchy_fails(self) -> None:
        base = self.root / "01-home"

        result = self.run_with_helpers(
            f'capture_state "{base}"',
            dump_status=1,
        )

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual("PNG-BYTES", (self.root / "01-home.png").read_text())
        self.assertFalse((self.root / "01-home.xml").exists())


if __name__ == "__main__":
    unittest.main()
