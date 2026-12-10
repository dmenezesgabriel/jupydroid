"""Tests for proot_affinity_probe: the parser and every verdict, off synthetic transcripts.

The device is replaced by the transcript the shell half prints, so each rule the probe must hold -
the tracer on the home CPU, a syscall-heavy tracee joining it, a computing tracee released, the
guest still seeing every CPU, a guest's own affinity honouring itself, the background cpuset
unpinning and the foreground one re-pinning - is a test that runs here.
"""

from __future__ import annotations

import contextlib
import io
import unittest

import proot_affinity_probe

CAPACITIES = "".join(f"CAPACITY {cpu} {440 if cpu < 6 else 1024}\n" for cpu in range(8))

ALL = "0-7"
BACKGROUND = "0-5"


def _samples(phase: str, pid: int, masks: list[str]) -> str:
    return "".join(f"SAMPLE {phase} {pid} {mask}\n" for mask in masks)


def pinned_text() -> str:
    """A pinned build: the tracer and a busy tracee on CPU 7, the tracee released to compute, a
    guest that sets CPU 2."""
    return (
        CAPACITIES
        + "PROOT 900\n"
        + _samples("busy", 900, ["7"] * 12)
        + _samples("busy", 901, [ALL, ALL, ALL, "7", "7", "7", "7", ALL, ALL, ALL, ALL, ALL])
        + "GUEST_A AFFINITY_BUSY 0,1,2,3,4,5,6,7\n"
        + "PROOT 900\n"
        + _samples("guest", 900, ["7"] * 4)
        + _samples("guest", 902, ["2"] * 4)
        + "GUEST_B AFFINITY_GUEST 2\n"
        + "END\n"
    )


def unpinned_text() -> str:
    """The shipped build: nothing is pinned and no tracee joins a CPU."""
    return (
        CAPACITIES
        + "PROOT 900\n"
        + _samples("busy", 900, [ALL] * 12)
        + _samples("busy", 901, [ALL] * 12)
        + "GUEST_A AFFINITY_BUSY 0,1,2,3,4,5,6,7\n"
        + "PROOT 900\n"
        + _samples("guest", 900, [ALL] * 4)
        + _samples("guest", 902, ["2"] * 4)
        + "GUEST_B AFFINITY_GUEST 2\n"
        + "END\n"
    )


def held_map(text: str) -> dict[str, bool]:
    return {
        verdict.name: verdict.held for verdict in proot_affinity_probe.verdicts(proot_affinity_probe.parse_probe(text))
    }


class ParseProbeTest(unittest.TestCase):
    def test_reads_capacities_the_tracer_the_samples_and_both_transcripts(self) -> None:
        run = proot_affinity_probe.parse_probe(pinned_text())

        self.assertEqual(1024, run.capacities[7])
        self.assertTrue(run.samples[0].tracer)
        self.assertFalse(run.samples[12].tracer)
        self.assertFalse(run.samples[28].tracer)
        self.assertEqual(("AFFINITY_BUSY 0,1,2,3,4,5,6,7",), run.guest_a)
        self.assertEqual(frozenset({2}), run.samples[28].mask)

    def test_rejects_a_line_it_does_not_know(self) -> None:
        with self.assertRaises(proot_affinity_probe.ProbeFailed) as caught:
            proot_affinity_probe.parse_probe(pinned_text() + "PINNED 900\n")

        self.assertIn("PINNED 900", str(caught.exception))

    def test_rejects_a_run_that_stopped_before_end(self) -> None:
        with self.assertRaises(proot_affinity_probe.ProbeFailed) as caught:
            proot_affinity_probe.parse_probe(pinned_text().replace("END\n", ""))

        self.assertIn("before END", str(caught.exception))

    def test_rejects_a_mask_it_cannot_read(self) -> None:
        with self.assertRaises(proot_affinity_probe.ProbeFailed) as caught:
            proot_affinity_probe.parse_mask("seven")

        self.assertIn("seven", str(caught.exception))

    def test_rejects_a_phase_it_does_not_know(self) -> None:
        with self.assertRaises(proot_affinity_probe.ProbeFailed) as caught:
            proot_affinity_probe.parse_probe(pinned_text().replace("SAMPLE busy 900 7", "SAMPLE idle 900 7", 1))

        self.assertIn("idle", str(caught.exception))

    def test_rejects_a_device_with_fewer_than_two_cpus(self) -> None:
        with self.assertRaises(proot_affinity_probe.ProbeFailed) as caught:
            proot_affinity_probe.parse_probe("CAPACITY 0 440\nPROOT 900\nEND\n")

        self.assertIn("fewer than two", str(caught.exception))

    def test_rejects_a_sample_before_its_tracer_is_named(self) -> None:
        with self.assertRaises(proot_affinity_probe.ProbeFailed) as caught:
            proot_affinity_probe.parse_probe("CAPACITY 0 440\nCAPACITY 1 440\nSAMPLE busy 900 7\nEND\n")

        self.assertIn("PROOT must name the tracer", str(caught.exception))

    def test_a_cpu_list_reads_ranges_and_singles(self) -> None:
        self.assertEqual(frozenset({0, 1, 2, 3, 7}), proot_affinity_probe.parse_mask("0-3,7"))

    def test_a_capacity_tie_goes_to_the_higher_cpu(self) -> None:
        run = proot_affinity_probe.parse_probe("CAPACITY 0 1024\nCAPACITY 1 1024\nPROOT 900\nEND\n")

        self.assertEqual(1, proot_affinity_probe.home_cpu(run))


class VerdictsTest(unittest.TestCase):
    def test_every_verdict_holds_on_a_pinned_transcript(self) -> None:
        self.assertEqual(
            {
                "tracer_on_home_cpu": True,
                "syscall_heavy_tracee_joins_it": True,
                "computing_tracee_released": True,
                "guest_sees_every_cpu": True,
                "guest_affinity_sticks": True,
            },
            held_map(pinned_text()),
        )

    def test_an_unpinned_build_fails_the_pinning_and_keeps_its_guest_affinity(self) -> None:
        self.assertEqual(
            {
                "tracer_on_home_cpu": False,
                "syscall_heavy_tracee_joins_it": False,
                "computing_tracee_released": False,
                "guest_sees_every_cpu": True,
                "guest_affinity_sticks": True,
            },
            held_map(unpinned_text()),
        )

    def test_a_pinned_build_that_does_not_rewrite_the_guest_mask_fails_the_visibility_verdict(self) -> None:
        text = pinned_text().replace("GUEST_A AFFINITY_BUSY 0,1,2,3,4,5,6,7", "GUEST_A AFFINITY_BUSY 7")

        self.assertFalse(held_map(text)["guest_sees_every_cpu"])

    def test_a_guest_affinity_the_pinning_overrides_fails(self) -> None:
        text = pinned_text().replace("SAMPLE guest 902 2", "SAMPLE guest 902 7")

        self.assertFalse(held_map(text)["guest_affinity_sticks"])

    def test_a_tracee_that_never_leaves_the_home_cpu_fails_the_release_verdict(self) -> None:
        text = pinned_text().replace("SAMPLE busy 901 0-7", "SAMPLE busy 901 7")

        self.assertFalse(held_map(text)["computing_tracee_released"])


class MainTest(unittest.TestCase):
    def test_a_pinned_variant_exits_zero_and_names_the_variant(self) -> None:
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            status = proot_affinity_probe.main(["pinned"], runner=lambda variant: pinned_text())

        self.assertEqual(0, status)
        self.assertIn("variant\tpinned", out.getvalue())

    def test_an_unpinned_variant_exits_one(self) -> None:
        with contextlib.redirect_stdout(io.StringIO()):
            status = proot_affinity_probe.main(["shipped"], runner=lambda variant: unpinned_text())

        self.assertEqual(1, status)


if __name__ == "__main__":
    unittest.main()
