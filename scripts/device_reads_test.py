"""Tests for device-reads.sh - the device reads every driver shares.

Every driver reads the device through the same adb invocation: the app's files, its pid, a
workspace file, a command in the app's process. Those reads were copied by hand into dozens of
scripts; one copy means one behaviour and one place to change it.

    python3 -m unittest discover -s scripts -p '*_test.py'
"""

from __future__ import annotations

import os
import pathlib
import subprocess
import tempfile
import unittest

DEVICE_READS = pathlib.Path(__file__).parent / "device-reads.sh"


class DeviceReadsTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.log = pathlib.Path(self.tmp.name) / "adb.log"

    def run_with_helpers(
        self,
        body: str,
        *,
        output: str = "",
        status: int = 0,
        extra_environment: dict[str, str] | None = None,
    ) -> subprocess.CompletedProcess[str]:
        env = {key: value for key, value in os.environ.items() if key not in {"ANDROID_SERIAL", "MAESTRO_DEVICE"}}
        env.update(
            {
                "ADB_LOG": str(self.log),
                "FAKE_OUTPUT": output,
                "FAKE_STATUS": str(status),
                **(extra_environment or {}),
            }
        )
        script = f"""
set -euo pipefail
APP=com.example.app
NOTEBOOK_DIR=files/spaces/base/home/jupydroid
WS=files/spaces/base/home/jupydroid
ADB=adb
adb() {{
  printf '%s\\n' "$*" >> "$ADB_LOG"
  printf '%b' "$FAKE_OUTPUT"
  return "$FAKE_STATUS"
}}
. "{DEVICE_READS}"
{body}
"""
        completed = subprocess.run(
            ["bash", "-c", script],
            env=env,
            capture_output=True,
        )
        return subprocess.CompletedProcess(
            completed.args,
            completed.returncode,
            completed.stdout.decode(),
            completed.stderr.decode(),
        )

    def invocations(self) -> list[str]:
        if not self.log.exists():
            return []
        return self.log.read_text().splitlines()

    def test_adb_shell_passes_the_command_and_selects_the_serial(self) -> None:
        result = self.run_with_helpers(
            "adb_shell getprop ro.product.model",
            output="SM-X216B\\r\\n",
            extra_environment={"ANDROID_SERIAL": "serial-1"},
        )

        self.assertEqual(0, result.returncode)
        self.assertEqual("SM-X216B\r\n", result.stdout)
        self.assertEqual(["-s serial-1 shell getprop ro.product.model"], self.invocations())

    def test_in_app_runs_the_script_through_run_as_and_strips_carriage_returns(self) -> None:
        result = self.run_with_helpers(
            'in_app "ls files"',
            output="one\\r\\ntwo\\r\\n",
            extra_environment={"ANDROID_SERIAL": "serial-1"},
        )

        self.assertEqual(0, result.returncode)
        self.assertEqual("one\ntwo\n", result.stdout)
        self.assertEqual(
            ["-s serial-1 shell run-as com.example.app sh -c 'ls files'"],
            self.invocations(),
        )

    def test_app_pid_reads_the_package_pid(self) -> None:
        result = self.run_with_helpers(
            "app_pid",
            output="1234\\r\\n",
            extra_environment={"ANDROID_SERIAL": "serial-1"},
        )

        self.assertEqual(0, result.returncode)
        self.assertEqual("1234\n", result.stdout)
        self.assertEqual(["-s serial-1 shell pidof com.example.app"], self.invocations())

    def test_app_pid_is_empty_when_the_process_is_gone(self) -> None:
        result = self.run_with_helpers(
            'pid="$(app_pid || true)"; printf "pid=%s\\n" "$pid"',
            status=1,
            extra_environment={"ANDROID_SERIAL": "serial-1"},
        )

        self.assertEqual(0, result.returncode)
        self.assertEqual("pid=\n", result.stdout)

    def test_require_app_pid_fails_with_the_package_name_when_the_process_is_gone(self) -> None:
        result = self.run_with_helpers("require_app_pid")

        self.assertEqual(1, result.returncode)
        self.assertIn("com.example.app", result.stderr)
        self.assertIn("process is gone", result.stderr)

    def test_require_app_pid_prints_the_first_pid(self) -> None:
        result = self.run_with_helpers("require_app_pid", output="1234 5678\\r\\n")

        self.assertEqual(0, result.returncode)
        self.assertEqual("1234\n", result.stdout)

    def test_on_disk_tests_a_file_in_the_workspace(self) -> None:
        present = self.run_with_helpers(
            'on_disk "notes.py"',
            extra_environment={"ANDROID_SERIAL": "serial-1"},
        )
        self.assertEqual(0, present.returncode)
        self.log.unlink()
        absent = self.run_with_helpers(
            'on_disk "notes.py"',
            status=1,
            extra_environment={"ANDROID_SERIAL": "serial-1"},
        )

        self.assertEqual(1, absent.returncode)
        self.assertEqual(
            ['-s serial-1 shell run-as com.example.app test -e "files/spaces/base/home/jupydroid/notes.py"'],
            self.invocations(),
        )

    def test_app_path_exists_tests_a_path_in_the_apps_files(self) -> None:
        result = self.run_with_helpers(
            'app_path_exists "files/spaces/space-1/config.json"',
            extra_environment={"ANDROID_SERIAL": "serial-1"},
        )

        self.assertEqual(0, result.returncode)
        self.assertEqual(
            ["-s serial-1 shell run-as com.example.app test -e files/spaces/space-1/config.json"],
            self.invocations(),
        )

    def test_read_on_disk_cats_the_workspace_file_without_carriage_returns(self) -> None:
        result = self.run_with_helpers(
            'read_on_disk "notes.py"',
            output="value = 1\\r\\n",
            extra_environment={"ANDROID_SERIAL": "serial-1"},
        )

        self.assertEqual(0, result.returncode)
        self.assertEqual("value = 1\n", result.stdout)
        self.assertEqual(
            ["-s serial-1 shell run-as com.example.app cat 'files/spaces/base/home/jupydroid/notes.py'"],
            self.invocations(),
        )

    def test_read_ws_reads_or_reports_absent_from_the_given_workspace(self) -> None:
        result = self.run_with_helpers(
            'read_ws "notes.py"',
            output="<absent>\\r\\n",
            extra_environment={"ANDROID_SERIAL": "serial-1"},
        )

        self.assertEqual("<absent>\n", result.stdout)
        self.assertEqual(
            [
                "-s serial-1 shell run-as com.example.app sh -c "
                '\'test -f "files/spaces/base/home/jupydroid/notes.py" && '
                'cat "files/spaces/base/home/jupydroid/notes.py" || echo "<absent>"\''
            ],
            self.invocations(),
        )

    def test_whichever_serial_variable_is_set_selects_the_device(self) -> None:
        result = self.run_with_helpers(
            "adb_shell true",
            extra_environment={"MAESTRO_DEVICE": "tablet-1"},
        )

        self.assertEqual(0, result.returncode)
        self.assertEqual(["-s tablet-1 shell true"], self.invocations())


if __name__ == "__main__":
    unittest.main()
