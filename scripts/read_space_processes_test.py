#!/usr/bin/env python3
"""Pins `read_space_processes.py` on the `ps`, `dumpsys meminfo` and `/proc` shapes the tablet reports."""

from __future__ import annotations

import pathlib
import tempfile
import unittest

from read_space_processes import (
    entries_of,
    kind_of,
    memory_totals_of,
    role_of,
    role_totals,
    sample_of,
)

#: `ps -A -o PID,PPID,RSS,ARGS` on the tablet, trimmed to the process set one idle Space holds.
PS = (
    "  PID  PPID    RSS ARGS\n"
    " 4072  3588    360 libproot.so -r /data/user/0/com.jupydroid.app/files/spaces/base -0 "
    "-w /home/jupydroid /usr/bin/python3 -m jupyter_server --ServerApp.port=0\n"
    " 4073  4072  20640 python3 -m jupyter_server --ServerApp.ip=127.0.0.1\n"
    " 4320  4073   9412 python3.12 -m jupydroid_kernel -f /run/kernel-b800.json --log-level=DEBUG\n"
    " 9546  3588    204 libproot.so -r /data/user/0/com.jupydroid.app/files/spaces/base -0 /usr/bin/pylsp\n"
    " 2000  4073     20 libproot.so -r /data/user/0/com.jupydroid.app/files/spaces/base -0 /bin/zsh\n"
    " 2001  2000    100 zsh\n"
    "  999  3588  110000 com.jupydroid.app\n"
    " 3000  1980   2976 sh -c uiautomator dump /sdcard/footprint-ui.xml\n"
)

#: `dumpsys meminfo <pid>` for one proot process, the summary the reader needs.
MEMINFO = """Applications Memory Usage (in Kilobytes):
Uptime: 1568373021 Realtime: 1827081693
                   Pss  Private  Private  SwapPss      Rss
                 Total    Dirty    Clean    Dirty    Total
                ------   ------   ------   ------   ------
  Native Heap        0        0        0        0        0
        Stack       16       16        0       72       16
        TOTAL   116547     6476     8356    99144    19980

 App Summary
                       Pss(KB)                        Rss(KB)
                        ------                         ------
           Java Heap:        0                              0
           TOTAL PSS:      358            TOTAL RSS:      292       TOTAL SWAP PSS:      164
"""

#: `/proc/<pid>/stat` before and after a 2 s idle window; utime/stime are fields 14 and 15.
STAT_BEFORE = "4073 (python3) S 4072 1980 0 0 -1 4194304 1 2 3 4 1091 211 0 0 20 0 6 0\n"
STAT_AFTER = STAT_BEFORE.replace(" 1091 211 ", " 1111 221 ")


def write_sample(directory: pathlib.Path, *, omit_after: int | None = None) -> None:
    """One measured state directory, as `footprint-runtime-driver.sh` writes it."""
    directory.mkdir(parents=True, exist_ok=True)
    (directory / "ps-before.txt").write_text(PS, encoding="utf-8")
    (directory / "elapsed-seconds.txt").write_text("2.0\n", encoding="utf-8")
    (directory / "clock-ticks.txt").write_text("100\n", encoding="utf-8")
    for entry in entries_of(PS):
        if role_of(entry.arguments) is None:
            continue
        (directory / f"stat-{entry.pid}-before.txt").write_text(STAT_BEFORE, encoding="utf-8")
        if entry.pid != omit_after:
            (directory / f"stat-{entry.pid}-after.txt").write_text(STAT_AFTER, encoding="utf-8")
        (directory / f"meminfo-{entry.pid}.txt").write_text(MEMINFO, encoding="utf-8")


class EntriesTest(unittest.TestCase):
    def test_every_process_is_read_with_its_arguments_whole(self) -> None:
        entries = entries_of(PS)

        self.assertEqual(8, len(entries))
        self.assertEqual((4072, 3588, 360), (entries[0].pid, entries[0].ppid, entries[0].rss_kb))
        self.assertIn("ServerApp.port=0", entries[0].arguments)

    def test_a_header_is_not_a_process(self) -> None:
        self.assertNotIn("PID", [entry.arguments for entry in entries_of(PS)])

    def test_a_line_without_four_fields_names_itself(self) -> None:
        with self.assertRaises(ValueError) as caught:
            entries_of("  PID  PPID    RSS ARGS\n 4072  3588    360\n")
        self.assertIn("4072", str(caught.exception))
        self.assertIn("PID, PPID, RSS, ARGS", str(caught.exception))


class RoleTest(unittest.TestCase):
    def test_the_server_is_its_proot_and_its_interpreter(self) -> None:
        self.assertEqual("server", role_of(entries_of(PS)[0].arguments))
        self.assertEqual("proot", kind_of(entries_of(PS)[0].arguments))
        self.assertEqual("server", role_of(entries_of(PS)[1].arguments))
        self.assertEqual("guest", kind_of(entries_of(PS)[1].arguments))

    def test_the_kernel_and_the_language_server_are_told_apart(self) -> None:
        self.assertEqual("kernel", role_of(entries_of(PS)[2].arguments))
        self.assertEqual("language-server", role_of(entries_of(PS)[3].arguments))

    def test_the_terminal_is_both_sides_of_its_proot(self) -> None:
        self.assertEqual("terminal", role_of(entries_of(PS)[4].arguments))
        self.assertEqual("terminal", role_of(entries_of(PS)[5].arguments))

    def test_the_app_and_a_host_shell_are_not_space_processes(self) -> None:
        self.assertIsNone(role_of(entries_of(PS)[6].arguments))
        self.assertIsNone(role_of(entries_of(PS)[7].arguments))


class MemoryTotalsTest(unittest.TestCase):
    def test_the_three_totals_are_read_apart(self) -> None:
        totals = memory_totals_of(MEMINFO)

        self.assertEqual((358, 292, 164), (totals.pss_kb, totals.rss_kb, totals.swap_kb))

    def test_a_bare_pid_spells_its_swap_without_the_pss_suffix(self) -> None:
        bare = (
            "Applications Memory Usage (in Kilobytes):\n"
            "           TOTAL PSS:    280            TOTAL RSS:    372      TOTAL SWAP (KB):        0\n"
        )

        totals = memory_totals_of(bare)

        self.assertEqual((280, 372, 0), (totals.pss_kb, totals.rss_kb, totals.swap_kb))

    def test_a_capture_without_totals_names_what_it_expected(self) -> None:
        with self.assertRaises(ValueError) as caught:
            memory_totals_of("Applications Memory Usage (in Kilobytes):\n")
        self.assertIn("TOTAL PSS", str(caught.exception))


class SampleTest(unittest.TestCase):
    def test_a_state_directory_is_one_reading_per_space_process(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            state = pathlib.Path(tmp) / "idle"
            write_sample(state)
            sample = sample_of(state)

        self.assertEqual(2.0, sample.elapsed_seconds)
        self.assertEqual(6, len(sample.readings))
        server = [reading for reading in sample.readings if reading.role == "server"]
        self.assertEqual([("guest", 300.0), ("proot", 300.0)], [(r.kind, r.cpu.total_ms) for r in server])

    def test_a_process_that_left_the_window_names_its_missing_snapshot(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            state = pathlib.Path(tmp) / "idle"
            write_sample(state, omit_after=4073)
            with self.assertRaises(ValueError) as caught:
                sample_of(state)

        self.assertIn("stat-4073-after.txt", str(caught.exception))

    def test_the_roles_add_up_to_their_processes(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            state = pathlib.Path(tmp) / "idle"
            write_sample(state)
            totals = role_totals(sample_of(state))

        by_role = {total.role: total for total in totals}
        self.assertEqual(716, by_role["server"].pss_kb)
        self.assertEqual(30.0, by_role["server"].cpu_percent)
        self.assertEqual(("kernel", "language-server", "server", "terminal"), tuple(by_role))

    def test_a_directory_with_no_space_process_refuses_to_read_as_zero(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            state = pathlib.Path(tmp) / "idle"
            state.mkdir()
            (state / "ps-before.txt").write_text("  PID  PPID    RSS ARGS\n  999  1  100 init\n", encoding="utf-8")
            (state / "elapsed-seconds.txt").write_text("2.0\n", encoding="utf-8")
            (state / "clock-ticks.txt").write_text("100\n", encoding="utf-8")
            with self.assertRaises(ValueError) as caught:
                sample_of(state)

        self.assertIn("no Space process", str(caught.exception))


if __name__ == "__main__":
    unittest.main()
