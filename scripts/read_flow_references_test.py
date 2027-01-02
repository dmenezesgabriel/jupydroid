#!/usr/bin/env python3
"""What the flow-reference census counts, and how it resolves a driver's prefixes."""

from __future__ import annotations

import io
import subprocess
import tempfile
import unittest
from pathlib import Path

from read_flow_references import (
    census_in,
    orphaned_flows,
    references_in,
    render,
    run,
    tracked_driver_files,
    tracked_flow_files,
)

_TREES: list[tempfile.TemporaryDirectory[str]] = []


def _tree(files: dict[str, str], tracked: list[str] | None = None) -> Path:
    """A git repository holding [files], with only the [tracked] paths committed."""
    directory = tempfile.TemporaryDirectory()
    _TREES.append(directory)
    root = Path(directory.name)
    for name, body in files.items():
        path = root / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(body, encoding="utf-8")
    subprocess.run(["git", "init", "-q"], cwd=root, check=True)
    names = sorted(files) if tracked is None else tracked
    if names:
        subprocess.run(["git", "add", "--", *names], cwd=root, check=True)
    return root


def tearDownModule() -> None:
    for directory in _TREES:
        directory.cleanup()
    _TREES.clear()


class ReferencesInTest(unittest.TestCase):
    """Which flow stems a driver runs, including the prefixes it builds."""

    def test_a_literal_maestro_path_names_that_flow(self):
        references = references_in('run_flow "$ROOT/.maestro/alpha.yaml" "$EVIDENCE"\n')

        self.assertEqual(frozenset({"alpha"}), references.exact)
        self.assertEqual(frozenset(), references.prefixes)

    def test_a_prefix_variable_plus_a_part_suffix_names_only_that_part(self):
        source = 'FLOWS="$ROOT/.maestro/text-output-url"\nrun_flow "$FLOWS-part1-open.yaml" "$EVIDENCE"\n'

        references = references_in(source)

        self.assertEqual(frozenset({"text-output-url-part1-open"}), references.exact)
        self.assertEqual(
            ["text-output-url-part2-open"],
            orphaned_flows(["text-output-url-part1-open", "text-output-url-part2-open"], [source]),
        )

    def test_a_loop_with_parameter_expansion_names_every_part_it_runs(self):
        source = (
            'FLOWS="$ROOT/.maestro/text-output-url"\n'
            "for part in part2-stdout part3-stderr; do\n"
            '  run_flow "$FLOWS-${part#part*-}.yaml" "$EVIDENCE/$part"\n'
            "done\n"
        )

        references = references_in(source)

        self.assertEqual(
            frozenset({"text-output-url-stdout", "text-output-url-stderr"}),
            references.exact,
        )

    def test_a_helper_passing_a_literal_argument_names_the_flow_it_runs(self):
        source = (
            "part() { # part <flow> <dir>\n"
            '  run_flow "$ROOT/.maestro/$1.yaml" "$OUT/$2"\n'
            "}\n"
            "part cell-frame-gutter-lines-open-settings open-settings\n"
        )

        references = references_in(source)

        self.assertEqual(frozenset({"cell-frame-gutter-lines-open-settings"}), references.exact)

    def test_a_scalar_assignment_named_in_a_dynamic_path_names_that_flow(self):
        source = (
            'if [ "$WIDTH_DP" -ge 840 ]; then FLOW=adaptive-two-panes; else FLOW=adaptive-one-pane; fi\n'
            'run_flow "$ROOT/.maestro/$FLOW.yaml" "$OUT"\n'
        )

        references = references_in(source)

        self.assertEqual(frozenset({"adaptive-two-panes", "adaptive-one-pane"}), references.exact)

    def test_an_array_loop_names_every_flow_it_drives(self):
        source = (
            "FLOWS=(1-open 2-tap 3-long-press)\n"
            'for flow in "${FLOWS[@]}"; do\n'
            '  run_flow "$ROOT/.maestro/tab-middle-press-$flow.yaml" "$out"\n'
            "done\n"
        )

        references = references_in(source)

        self.assertEqual(
            frozenset({"tab-middle-press-1-open", "tab-middle-press-2-tap", "tab-middle-press-3-long-press"}),
            references.exact,
        )

    def test_an_array_default_loop_names_the_case_flows_it_runs(self):
        source = (
            'CASES=("$@")\n'
            '[ "${#CASES[@]}" -gt 0 ] || CASES=(print display)\n'
            'for case in "${CASES[@]}"; do\n'
            '  RUN_FLOW="$ROOT/.maestro/search-hit-$case.yaml"\n'
            "done\n"
        )

        references = references_in(source)

        self.assertEqual(frozenset({"search-hit-print", "search-hit-display"}), references.exact)

    def test_an_indented_helper_call_chain_names_the_flow_at_its_end(self):
        source = (
            "flow_then_reads() {\n"
            '  run_flow "$ROOT/.maestro/$1" "$2"\n'
            "}\n"
            "demo_cell() {\n"
            '  flow_then_reads "$1" "$2"\n'
            "}\n"
            "run_demo() {\n"
            "  demo_cell window-key-row-demo-part1-cell.yaml out\n"
            "}\n"
        )

        references = references_in(source)

        self.assertEqual(frozenset({"window-key-row-demo-part1-cell"}), references.exact)

    def test_a_shared_prefix_does_not_claim_a_different_flow_family(self):
        source = 'FLOWS="$ROOT/.maestro/chat-in-tab"\nrun_flow "$FLOWS-part1-open-reveal-two-places.yaml" "$EVIDENCE"\n'

        orphans = orphaned_flows(
            ["chat-in-tab-part1-open-reveal-two-places", "chat-in-tab-demo-part1-two-panes"],
            [source],
        )

        self.assertEqual(["chat-in-tab-demo-part1-two-panes"], orphans)

    def test_a_commented_out_reference_is_not_coverage(self):
        source = (
            '# run_flow "$ROOT/.maestro/commented.yaml" "$EVIDENCE"\n'
            'run_flow "$ROOT/.maestro/live.yaml" "$EVIDENCE" # and $ROOT/.maestro/other.yaml\n'
        )

        references = references_in(source)

        self.assertEqual(frozenset({"live"}), references.exact)
        self.assertEqual(["commented", "other"], orphaned_flows(["commented", "live", "other"], [source]))

    def test_an_unresolved_dynamic_suffix_is_matched_only_at_a_boundary(self):
        source = 'run_flow "$ROOT/.maestro/search-hit-$case.yaml" "$EVIDENCE"\n'

        references = references_in(source)

        self.assertEqual(frozenset(), references.exact)
        self.assertEqual(frozenset({"search-hit-"}), references.prefixes)
        self.assertEqual(
            ["search-hidden"],
            orphaned_flows(["search-hit-print", "search-hidden"], [source]),
        )

    def test_an_untracked_or_fixture_path_does_not_name_a_flow(self):
        source = (
            'seed_file "$ROOT/.maestro/fixtures/alpha.yaml" "alpha.yaml"\n'
            'run_flow "$ROOT/.maestro/beta.yml" "$EVIDENCE"\n'
        )

        references = references_in(source)

        self.assertEqual(frozenset({"beta"}), references.exact)


class CensusTest(unittest.TestCase):
    """The census names every orphaned flow and every driver no tracked file names."""

    def test_a_driver_named_only_by_itself_is_unreferenced(self):
        root = _tree(
            {
                ".maestro/a.yaml": "appId: x\n",
                ".maestro/b.yaml": "appId: x\n",
                "scripts/run-a-driver.sh": 'run_flow "$ROOT/.maestro/a.yaml" "$E"\n',
                "scripts/run-b-driver.sh": 'run_flow "$ROOT/.maestro/b.yaml" "$E"\n',
                "README.md": "Run scripts/run-a-driver.sh for the first check.\n",
            }
        )

        census = census_in(root)

        self.assertEqual(("a", "b"), census.flows)
        self.assertEqual(("scripts/run-b-driver.sh",), census.unreferenced_drivers)
        self.assertEqual(("scripts/run-a-driver.sh", "scripts/run-b-driver.sh"), census.drivers)

    def test_a_driver_named_by_another_driver_is_referenced(self):
        root = _tree(
            {
                ".maestro/a.yaml": "appId: x\n",
                "scripts/run-a-driver.sh": "# see scripts/run-b-driver.sh\n",
                "scripts/run-b-driver.sh": 'run_flow "$ROOT/.maestro/a.yaml" "$E"\n',
            }
        )

        census = census_in(root)

        self.assertEqual(("scripts/run-a-driver.sh",), census.unreferenced_drivers)

    def test_a_longer_driver_filename_does_not_name_a_shorter_one(self):
        root = _tree(
            {
                ".maestro/a.yaml": "appId: x\n",
                "scripts/chat-mcp-settings-demo-driver.sh": "# chat-mcp-settings-demo-driver.sh\n",
                "scripts/settings-demo-driver.sh": 'run_flow "$ROOT/.maestro/a.yaml" "$E"\n',
            }
        )

        census = census_in(root)

        self.assertIn("scripts/settings-demo-driver.sh", census.unreferenced_drivers)

    def test_an_untracked_flow_or_driver_is_ignored(self):
        root = _tree(
            {
                ".maestro/tracked.yaml": "appId: x\n",
                ".maestro/untracked.yaml": "appId: x\n",
                "scripts/tracked-driver.sh": 'run_flow "$ROOT/.maestro/tracked.yaml" "$E"\n',
                "scripts/untracked-driver.sh": 'run_flow "$ROOT/.maestro/untracked.yaml" "$E"\n',
            },
            tracked=[".maestro/tracked.yaml", "scripts/tracked-driver.sh"],
        )

        census = census_in(root)

        self.assertEqual(("tracked",), census.flows)
        self.assertEqual(("scripts/tracked-driver.sh",), census.drivers)

    def test_only_tracked_top_level_yaml_flows_and_driver_scripts_are_listed(self):
        root = _tree(
            {
                ".maestro/one.yaml": "appId: x\n",
                ".maestro/two.yml": "appId: x\n",
                ".maestro/fixtures/fixture.yaml": "appId: x\n",
                ".maestro/notes.md": "notes\n",
                "scripts/one-driver.sh": "true\n",
                "scripts/helper.sh": "true\n",
            }
        )

        self.assertEqual([Path(".maestro/one.yaml"), Path(".maestro/two.yml")], tracked_flow_files(root))
        self.assertEqual([Path("scripts/one-driver.sh")], tracked_driver_files(root))


class RenderTest(unittest.TestCase):
    """The census prints its summaries and the full names it found."""

    def test_the_summary_and_both_lists_are_printed(self):
        root = _tree(
            {
                ".maestro/a.yaml": "appId: x\n",
                ".maestro/b.yaml": "appId: x\n",
                "scripts/run-a-driver.sh": 'run_flow "$ROOT/.maestro/a.yaml" "$E"\n',
            }
        )

        printed = render(census_in(root))

        self.assertIn("flow references", printed)
        self.assertIn("flows: 2", printed)
        self.assertIn("run by a driver: 1", printed)
        self.assertIn("orphaned flows: 1", printed)
        self.assertIn("  .maestro/b.yaml", printed)
        self.assertIn("drivers: 1", printed)
        self.assertIn("referenced drivers: 0", printed)
        self.assertIn("unreferenced drivers: 1", printed)
        self.assertIn("  scripts/run-a-driver.sh", printed)


class RunTest(unittest.TestCase):
    """The command renders a tracked census and refuses an empty one."""

    def test_a_tracked_tree_renders_and_exits_zero(self):
        root = _tree(
            {
                ".maestro/a.yaml": "appId: x\n",
                "scripts/run-a-driver.sh": 'run_flow "$ROOT/.maestro/a.yaml" "$E"\n',
            }
        )
        out, errors = io.StringIO(), io.StringIO()

        status = run(root, out, errors)

        self.assertEqual(0, status)
        self.assertIn("flows: 1", out.getvalue())
        self.assertEqual("", errors.getvalue())

    def test_a_tree_with_no_flows_or_drivers_is_an_error_not_a_zero(self):
        root = _tree({"README.md": "empty\n"})
        out, errors = io.StringIO(), io.StringIO()

        status = run(root, out, errors)

        self.assertEqual(1, status)
        self.assertIn("no flows", errors.getvalue())


if __name__ == "__main__":
    unittest.main()
