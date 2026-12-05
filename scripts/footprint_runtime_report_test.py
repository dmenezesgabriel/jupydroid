#!/usr/bin/env python3
"""Pins `footprint_runtime_report.py` on the cycle directories the runtime driver writes."""

from __future__ import annotations

import pathlib
import tempfile
import unittest

from footprint_runtime_report import boot_of, cycles_of, report

#: A healthy cycle's `JupydroidSpace` stages, in the default `adb logcat -d` format.
LOGCAT = """11-30 20:30:01.000  3588  3588 I JupydroidSpace: {"stage":"starting jupyter_server for Space base"}
11-30 20:30:12.500  3588  3588 I JupydroidSpace: {"stage":"jupyter_server listening on http://127.0.0.1:46281/"}
11-30 20:31:00.000  3588  4103 I JupydroidSpace: {"stage":"kernel.session.requested","path":"x.ipynb"}
11-30 20:31:02.500  3588  4103 I JupydroidSpace: {"stage":"kernel.session.opened","kernelId":"k","sessionId":"s"}
11-30 20:31:03.000  3588  4103 I JupydroidSpace: {"stage":"kernel.socket.opened","kernelId":"k","sessionId":"s"}
11-30 20:31:03.800  3588  9538 I JupydroidSpace: {"stage":"kernel.socket.connected","kernelId":"k","sessionId":"s"}
"""

PS = """  PID  PPID    RSS ARGS
 4073  4072  20640 python3 -m jupyter_server --ServerApp.ip=127.0.0.1
 4320  4073   9412 python3.12 -m jupydroid_kernel -f /run/kernel-b800.json
"""
MEMINFO = "           TOTAL PSS:      358            TOTAL RSS:      292       TOTAL SWAP PSS:      164\n"
STAT_BEFORE = "4073 (python3) S 1 2 3 4 5 6 7 8 9 10 1091 211 0 0\n"
STAT_AFTER = STAT_BEFORE.replace(" 1091 211 ", " 1111 221 ")


def write_cycle(root: pathlib.Path, name: str, logcat: str = LOGCAT) -> pathlib.Path:
    """One cycle directory: the captured logcat and an idle sample of two Space processes."""
    cycle = root / name
    idle = cycle / "idle"
    idle.mkdir(parents=True)
    (cycle / "logcat.txt").write_text(logcat, encoding="utf-8")
    (idle / "ps-before.txt").write_text(PS, encoding="utf-8")
    (idle / "elapsed-seconds.txt").write_text("2.0\n", encoding="utf-8")
    (idle / "clock-ticks.txt").write_text("100\n", encoding="utf-8")
    for pid in (4073, 4320):
        (idle / f"stat-{pid}-before.txt").write_text(STAT_BEFORE, encoding="utf-8")
        (idle / f"stat-{pid}-after.txt").write_text(STAT_AFTER, encoding="utf-8")
        (idle / f"meminfo-{pid}.txt").write_text(MEMINFO, encoding="utf-8")
    return cycle


class BootTest(unittest.TestCase):
    def test_the_three_intervals_are_read_from_the_apps_own_stages(self) -> None:
        boot = boot_of(LOGCAT)

        self.assertEqual((11_500, 2_500, 800), (boot.server_ms, boot.kernel_spawn_ms, boot.kernel_handshake_ms))

    def test_the_prestarted_spare_is_timed_from_the_server_listening(self) -> None:
        with_spare = LOGCAT.replace(
            "11-30 20:31:00.000",
            "11-30 20:30:20.000  3588  4103 I JupydroidSpace: "
            '{"stage":"kernel.spare.started","kernelId":"k","name":"python3"}\n11-30 20:31:00.000',
        )

        self.assertEqual(7_500, boot_of(with_spare).spare_ms)

    def test_a_run_without_a_spare_does_not_report_a_zero(self) -> None:
        self.assertIsNone(boot_of(LOGCAT).spare_ms)

    def test_a_run_that_never_listened_names_the_missing_stage(self) -> None:
        without = "\n".join(line for line in LOGCAT.splitlines() if "listening" not in line)

        with self.assertRaises(ValueError) as caught:
            boot_of(without)

        self.assertIn("server.listening", str(caught.exception))

    def test_a_handshake_that_never_connected_is_absent_rather_than_zero(self) -> None:
        without = "\n".join(line for line in LOGCAT.splitlines() if "socket.connected" not in line)

        self.assertIsNone(boot_of(without).kernel_handshake_ms)


class CyclesTest(unittest.TestCase):
    def test_every_cycle_is_read_from_its_logcat_and_idle_sample(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            write_cycle(root, "cycle-1")
            write_cycle(root, "cycle-2")
            cycles = cycles_of(root)

        self.assertEqual(["cycle-1", "cycle-2"], [cycle.label for cycle in cycles])
        self.assertEqual(11_500, cycles[0].boot.server_ms)
        self.assertEqual(2, len(cycles[0].sample.readings))

    def test_a_root_with_no_cycle_names_what_it_expected(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            with self.assertRaises(ValueError) as caught:
                cycles_of(pathlib.Path(tmp))

        self.assertIn("cycle-*", str(caught.exception))

    def test_a_cycle_without_a_logcat_names_it(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            cycle = write_cycle(root, "cycle-1")
            (cycle / "logcat.txt").unlink()
            with self.assertRaises(ValueError) as caught:
                cycles_of(root)

        self.assertIn("logcat.txt", str(caught.exception))


class ReportTest(unittest.TestCase):
    def test_each_cycle_is_reported_beside_the_median_of_them(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            write_cycle(root, "cycle-1")
            write_cycle(root, "cycle-2", LOGCAT.replace("20:30:12.500", "20:30:14.500"))
            text = report(cycles_of(root))

        self.assertIn("== cycle-1", text)
        self.assertIn("== cycle-2", text)
        self.assertIn("== median of 2 cycles", text)
        self.assertIn("server.starting -> listening", text)
        self.assertIn("12500", text)
        self.assertIn("kernel spare", text)
        self.assertIn("kernel", text)


if __name__ == "__main__":
    unittest.main()
