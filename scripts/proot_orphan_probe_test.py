"""Tests for proot_orphan_probe: the part that turns a killed proot's readings into a verdict.

The device is replaced by a runner callable, so every rule the probe must hold - a tracee that
answers after the kill is a leftover, the CPU it burned is the ticks delta, a zombie is named -
is a test that runs here.
"""

from __future__ import annotations

import unittest

import proot_orphan_probe


def probe_text(
    tracee_lines: str = "SAMPLE 0 1235 R 340\nSAMPLE 1 1235 R 440\n",
    wall_ms: int = 1000,
    clk_tck: int = 100,
) -> str:
    """A probe run's output: one tracee, alive at both post-kill samples unless overridden."""
    return f"CLK_TCK {clk_tck}\nPROOT 1234\nTRACEE 1235\nTRACEE 1236\nKILL 1234\nWALL_MS {wall_ms}\n{tracee_lines}END\n"


class ParseProbeTest(unittest.TestCase):
    def test_reads_the_pids_the_clock_and_each_tracees_samples(self) -> None:
        run = proot_orphan_probe.parse_probe(probe_text())

        self.assertEqual(100, run.clk_tck)
        self.assertEqual(1000, run.wall_ms)
        self.assertEqual(1234, run.proot_pid)
        self.assertEqual([1235, 1236], [tracee.pid for tracee in run.tracees])
        self.assertEqual("R", run.tracees[0].after.state if run.tracees[0].after else None)
        self.assertEqual(440, run.tracees[0].after.ticks if run.tracees[0].after else None)
        self.assertIsNone(run.tracees[1].after)

    def test_rejects_a_line_it_does_not_know(self) -> None:
        with self.assertRaises(proot_orphan_probe.ProbeFailed) as caught:
            proot_orphan_probe.parse_probe(probe_text() + "LEFTOVER 1235\n")

        self.assertIn("LEFTOVER 1235", str(caught.exception))

    def test_rejects_a_run_with_no_proot(self) -> None:
        with self.assertRaises(proot_orphan_probe.ProbeFailed) as caught:
            proot_orphan_probe.parse_probe("CLK_TCK 100\nEND\n")

        self.assertIn("PROOT", str(caught.exception))

    def test_rejects_a_wall_that_cannot_divide(self) -> None:
        with self.assertRaises(proot_orphan_probe.ProbeFailed) as caught:
            proot_orphan_probe.parse_probe(probe_text(wall_ms=0))

        self.assertIn("WALL_MS 0", str(caught.exception))


class LeftoversTest(unittest.TestCase):
    def test_a_tracee_answering_after_the_kill_is_a_leftover(self) -> None:
        found = proot_orphan_probe.leftovers(proot_orphan_probe.parse_probe(probe_text()))

        self.assertEqual(1, len(found))
        self.assertEqual(1235, found[0].pid)
        self.assertAlmostEqual(100.0, found[0].cpu_percent)
        self.assertFalse(found[0].zombie)

    def test_a_tracee_absent_from_the_last_sample_died(self) -> None:
        text = probe_text(tracee_lines="")

        self.assertEqual([], proot_orphan_probe.leftovers(proot_orphan_probe.parse_probe(text)))

    def test_a_zombie_is_named(self) -> None:
        text = probe_text(tracee_lines="SAMPLE 0 1235 Z 340\nSAMPLE 1 1235 Z 340\n")

        found = proot_orphan_probe.leftovers(proot_orphan_probe.parse_probe(text))

        self.assertTrue(found[0].zombie)
        self.assertAlmostEqual(0.0, found[0].cpu_percent)

    def test_the_clock_ticks_scale_the_cpu(self) -> None:
        text = probe_text(tracee_lines="SAMPLE 0 1235 R 0\nSAMPLE 1 1235 R 50\n", clk_tck=250, wall_ms=2000)

        found = proot_orphan_probe.leftovers(proot_orphan_probe.parse_probe(text))

        self.assertAlmostEqual(10.0, found[0].cpu_percent)


class MainTest(unittest.TestCase):
    def test_a_leftover_run_exits_red(self) -> None:
        code = proot_orphan_probe.main(["shipped"], runner=lambda variant: probe_text())

        self.assertEqual(1, code)

    def test_a_clean_run_exits_green(self) -> None:
        code = proot_orphan_probe.main(["shipped"], runner=lambda variant: probe_text(tracee_lines=""))

        self.assertEqual(0, code)


if __name__ == "__main__":
    unittest.main()
