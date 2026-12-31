"""Tests for server-reads.sh - the reads of a running Space every driver shares.

Every driver that inspects a Space reads its server's connection file, its process lines, its
pids, or a command inside Thesis's root the same way. Those reads were copied by hand into dozens
of scripts; one copy means one behaviour and one place to change it.

    python3 -m unittest discover -s scripts -p '*_test.py'
"""

from __future__ import annotations

import os
import pathlib
import subprocess
import tempfile
import unittest

SERVER_READS = pathlib.Path(__file__).parent / "server-reads.sh"

PS_OUTPUT = (
    "101 1 9000 libproot.so -r files/spaces/base -m jupyter_server "
    "--ServerApp.ip=127.0.0.1 --ServerApp.token=secret\n"
    "202 1 8000 libproot.so -r files/spaces/space-1 -m jupyter_server "
    "--ServerApp.ip=127.0.0.1 --ServerApp.token=other\n"
    "303 1 7000 python -m jupyter_server --ServerApp.ip=127.0.0.1\n"
)
PIDS_OUTPUT = "101 python -m jupyter_server --foo\n202 python -m jupyter_server --bar\n"
INFO_OUTPUT = '{"port": 8888, "token": "abc"}\r\n'
THESIS_OUTPUT = "stats\r\n"


class ServerReadsTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = pathlib.Path(self.tmp.name)
        self.log = self.root / "adb.log"

    def run_with_helpers(
        self,
        body: str,
        *,
        extra_environment: dict[str, str] | None = None,
    ) -> subprocess.CompletedProcess[str]:
        env = {key: value for key, value in os.environ.items() if key not in {"ANDROID_SERIAL", "MAESTRO_DEVICE"}}
        env.update(
            {
                "ADB_LOG": str(self.log),
                "APP": "com.example.app",
                "THESIS": "files/spaces/space-1",
                **(extra_environment or {}),
            }
        )
        script = f"""
set -euo pipefail
PS_OUTPUT="${{PS_OUTPUT:-}}"
PIDS_OUTPUT="${{PIDS_OUTPUT:-}}"
INFO_OUTPUT="${{INFO_OUTPUT:-}}"
THESIS_OUTPUT="${{THESIS_OUTPUT:-}}"
ADB=adb
adb() {{
  printf '%s\\n' "$*" >>"$ADB_LOG"
  case "$*" in
    *"ps -A -o PID,PPID,RSS,CMDLINE"*) printf '%s' "$PS_OUTPUT" ;;
    *"ps -A -o PID,CMDLINE | grep -- '-m jupyter_server'"*) printf '%s' "$PIDS_OUTPUT" ;;
    *"cat files/spaces/base/run/jpserver-[0-9]*.json"*) printf '%s' "$INFO_OUTPUT" ;;
    *"cd files/spaces/space-1 && ls usr/local/share/jupyter/kernels"*) printf '%s' "$THESIS_OUTPUT" ;;
  esac
}}
. "{SERVER_READS}"
{body}
"""
        return subprocess.run(["bash", "-c", script], env=env, capture_output=True, text=True)

    def invocations(self) -> list[str]:
        if not self.log.exists():
            return []
        return self.log.read_text().splitlines()

    def test_servers_lists_each_server_without_its_flags(self) -> None:
        result = self.run_with_helpers("servers", extra_environment={"PS_OUTPUT": PS_OUTPUT})

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual(
            "101 1 9000 libproot.so -r files/spaces/base -m jupyter_server\n"
            "202 1 8000 libproot.so -r files/spaces/space-1 -m jupyter_server\n",
            result.stdout,
        )

    def test_servers_in_lists_only_one_spaces_servers(self) -> None:
        result = self.run_with_helpers("servers_in space-1", extra_environment={"PS_OUTPUT": PS_OUTPUT})

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual("202 1 8000 libproot.so -r files/spaces/space-1 -m jupyter_server\n", result.stdout)

    def test_servers_is_empty_when_none_runs(self) -> None:
        result = self.run_with_helpers("servers", extra_environment={"PS_OUTPUT": ""})

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual("", result.stdout)

    def test_servers_under_counts_each_spaces_servers(self) -> None:
        result = self.run_with_helpers(
            "servers_under base; servers_under space-1; servers_under space-9",
            extra_environment={"PS_OUTPUT": PS_OUTPUT},
        )

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual("1\n1\n0\n", result.stdout)

    def test_expect_servers_passes_on_the_expected_count(self) -> None:
        result = self.run_with_helpers("expect_servers base 1; echo after", extra_environment={"PS_OUTPUT": PS_OUTPUT})

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual("after\n", result.stdout)

    def test_expect_servers_fails_with_the_count_it_saw(self) -> None:
        result = self.run_with_helpers("expect_servers base 2", extra_environment={"PS_OUTPUT": PS_OUTPUT})

        self.assertEqual(1, result.returncode)
        self.assertEqual("expected 2 server(s) under base, saw 1\n", result.stderr)

    def test_server_pids_prints_only_the_pids(self) -> None:
        result = self.run_with_helpers("server_pids", extra_environment={"PIDS_OUTPUT": PIDS_OUTPUT})

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual("101\n202\n", result.stdout)

    def test_server_pids_is_empty_when_none_runs(self) -> None:
        result = self.run_with_helpers("server_pids", extra_environment={"PIDS_OUTPUT": ""})

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual("", result.stdout)

    def test_server_info_reads_and_strips_the_connection_file(self) -> None:
        result = self.run_with_helpers("server_info", extra_environment={"INFO_OUTPUT": INFO_OUTPUT})

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual('{"port": 8888, "token": "abc"}\n', result.stdout)
        self.assertEqual(
            [
                "shell run-as com.example.app sh -c 'cat files/spaces/base/run/jpserver-[0-9]*.json'",
            ],
            self.invocations(),
        )

    def test_in_thesis_runs_a_command_in_the_app_shell_inside_thesis(self) -> None:
        result = self.run_with_helpers(
            "in_thesis 'ls usr/local/share/jupyter/kernels'",
            extra_environment={"THESIS_OUTPUT": THESIS_OUTPUT},
        )

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertEqual("stats\n", result.stdout)
        self.assertEqual(
            [
                "shell run-as com.example.app sh -c 'cd files/spaces/space-1 && ls usr/local/share/jupyter/kernels'",
            ],
            self.invocations(),
        )


if __name__ == "__main__":
    unittest.main()
