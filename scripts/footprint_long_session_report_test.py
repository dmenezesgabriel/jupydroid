#!/usr/bin/env python3
"""Pins `footprint_long_session_report.py` on a long-session driver's cycle directories."""

from __future__ import annotations

import contextlib
import io
import pathlib
import tempfile
import unittest

from footprint_long_session_report import cycle_of, main, report, state_of

MEMINFO = """\
** MEMINFO in pid {pid} [com.jupydroid.app] **
           TOTAL PSS: {pss}            TOTAL RSS: {rss}       TOTAL SWAP PSS: 0

 App Summary
           Java Heap:        1
         Native Heap:        2
                Code:        3
               Stack:        4
            Graphics:        5
       Private Other:        6
              System:        7

 Objects
               Views: {views}         ViewRootImpl: {view_roots}
         AppContexts: {contexts}           Activities: {activities}
              Assets:        0        AssetManagers:        0
       Local Binders: {local}        Proxy Binders: {proxy}
       Parcel memory:        0         Parcel count:        0
    Death Recipients:        0             WebViews: {web_views}
"""


def write_state(
    directory: pathlib.Path,
    *,
    pss: int = 85_000,
    rss: int = 129_000,
    views: int = 9,
    view_roots: int = 1,
    contexts: int = 6,
    activities: int = 1,
    local: int = 18,
    proxy: int = 63,
    web_views: int = 0,
    tabs: list[str] | None = None,
) -> None:
    directory.mkdir(parents=True, exist_ok=True)
    (directory / "meminfo.txt").write_text(
        MEMINFO.format(
            pid=334,
            pss=pss,
            rss=rss,
            views=views,
            view_roots=view_roots,
            contexts=contexts,
            activities=activities,
            local=local,
            proxy=proxy,
            web_views=web_views,
        ),
        encoding="utf-8",
    )
    if tabs is not None:
        (directory / "tabs.txt").write_text("".join(f"{tab}\n" for tab in tabs), encoding="utf-8")


def write_cycle(root: pathlib.Path, name: str, baseline: str | None, **states: dict[str, object]) -> None:
    cycle = root / name
    cycle.mkdir(parents=True, exist_ok=True)
    if baseline is not None:
        (cycle / "baseline.txt").write_text(f"{baseline}\n", encoding="utf-8")
    for state, readings in states.items():
        write_state(cycle / state, **readings)  # type: ignore[arg-type]


class StateTest(unittest.TestCase):
    def test_one_state_is_memory_and_the_tab_count(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            state = pathlib.Path(tmp) / "03-open-01"
            write_state(state, pss=100_000, views=11, tabs=["Tab: ~"])
            measured = state_of(state)
        self.assertEqual(
            ("03-open-01", 100_000, 11, 1),
            (measured.label, measured.memory.pss_kb, measured.memory.objects.views, measured.tabs),
        )

    def test_a_state_with_no_tab_reading_is_none(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            state = pathlib.Path(tmp) / "01-cold"
            write_state(state)
            self.assertIsNone(state_of(state).tabs)

    def test_an_empty_tab_reading_is_zero(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            state = pathlib.Path(tmp) / "29-closed"
            write_state(state, tabs=[])
            self.assertEqual(0, state_of(state).tabs)

    def test_a_state_missing_its_meminfo_names_the_file(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            state = pathlib.Path(tmp) / "02-workspace"
            state.mkdir()
            with self.assertRaises(ValueError) as caught:
                state_of(state)
        self.assertIn("meminfo.txt", str(caught.exception))


class CycleTest(unittest.TestCase):
    def test_a_cycle_reads_its_states_and_its_baseline(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            write_cycle(
                pathlib.Path(tmp),
                "cycle-1",
                "02-workspace",
                **{"02-workspace": {"pss": 90_000}, "29-closed": {"pss": 88_000}},
            )
            cycle = cycle_of(pathlib.Path(tmp) / "cycle-1")
        self.assertEqual("cycle-1", cycle.label)
        self.assertEqual("02-workspace", cycle.baseline)
        self.assertEqual(["02-workspace", "29-closed"], list(cycle.states))

    def test_a_cycle_without_a_baseline_says_so(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            write_cycle(pathlib.Path(tmp), "cycle-1", None, **{"02-workspace": {}})
            with self.assertRaises(ValueError) as caught:
                cycle_of(pathlib.Path(tmp) / "cycle-1")
        self.assertIn("baseline.txt", str(caught.exception))


class ReportTest(unittest.TestCase):
    def test_a_state_is_reported_with_its_series_across_cycles_and_its_growth(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            write_cycle(
                root, "cycle-1", "02-workspace", **{"02-workspace": {"pss": 90_000}, "29-closed": {"pss": 88_000}}
            )
            write_cycle(
                root, "cycle-2", "02-workspace", **{"02-workspace": {"pss": 91_000}, "29-closed": {"pss": 87_000}}
            )
            output = report(root)
        self.assertIn("02-workspace", output)
        self.assertIn("90000/91000", output)
        self.assertIn("+1000", output)
        self.assertEqual(2, sum(1 for line in output.splitlines() if line.startswith("02-workspace ")))

    def test_a_state_measured_in_one_cycle_shows_a_dash_and_no_growth(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            write_cycle(root, "cycle-1", "02-workspace", **{"02-workspace": {}, "13-transcript-2k": {"pss": 95_000}})
            write_cycle(root, "cycle-2", "02-workspace", **{"02-workspace": {}})
            output = report(root)
        transcript = next(line for line in output.splitlines() if line.startswith("13-transcript-2k"))
        self.assertIn("95000/-", transcript)
        self.assertIn("n/a", transcript)

    def test_the_object_counts_are_reported_across_cycles(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            write_cycle(
                root,
                "cycle-1",
                "02-workspace",
                **{"02-workspace": {"views": 9, "contexts": 6, "local": 18, "proxy": 63}},
            )
            write_cycle(
                root,
                "cycle-2",
                "02-workspace",
                **{"02-workspace": {"views": 12, "contexts": 7, "local": 20, "proxy": 70}},
            )
            output = report(root)
        self.assertIn("9/12", output)
        self.assertIn("6/7", output)
        self.assertIn("18/20", output)
        self.assertIn("63/70", output)

    def test_the_round_trip_is_printed_from_the_baseline_to_the_last_state(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            write_cycle(
                root,
                "cycle-1",
                "02-workspace",
                **{
                    "02-workspace": {"pss": 90_000, "views": 8, "tabs": ["Tab: Launcher"]},
                    "29-closed": {"pss": 88_000, "views": 7, "tabs": []},
                },
            )
            output = report(root)
        round_trip = next(line for line in output.splitlines() if line.startswith("cycle-1 "))
        self.assertIn("02-workspace -> 29-closed", round_trip)
        self.assertIn("-2000", round_trip)
        self.assertIn("tabs 1 -> 0", round_trip)

    def test_a_baseline_naming_a_missing_state_fails_loudly(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            write_cycle(root, "cycle-1", "02-workspace", **{"29-closed": {}})
            with self.assertRaises(ValueError) as caught:
                report(root)
        self.assertIn("02-workspace", str(caught.exception))

    def test_a_missing_cycle_directory_names_the_root(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            with self.assertRaises(ValueError) as caught:
                report(pathlib.Path(tmp))
        self.assertIn("cycle-*", str(caught.exception))


class MainTest(unittest.TestCase):
    def test_main_prints_the_report_for_the_root_it_is_given(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = pathlib.Path(tmp)
            write_cycle(root, "cycle-1", "02-workspace", **{"02-workspace": {"pss": 85_000}})
            captured = io.StringIO()
            with contextlib.redirect_stdout(captured):
                status = main([str(root)])
        self.assertEqual(0, status)
        self.assertIn("02-workspace", captured.getvalue())
        self.assertIn("85000", captured.getvalue())


if __name__ == "__main__":
    unittest.main()
