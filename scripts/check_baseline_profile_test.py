#!/usr/bin/env python3
"""Pins `check_baseline_profile.py`'s verdict: what the app's profile must state, and what it names.

The red case is the release as it shipped before the app's own rules were captured: a profile of
the libraries alone. `profgen dumpProfile` over that APK read 8,070 rules and one app class
(`Lcom/jupydroid/app/data/space/ArchiveSource;`), and no rule for the launch.
"""

from __future__ import annotations

import pathlib
import tempfile
import unittest

from check_baseline_profile import (
    MAIN_ACTIVITY,
    MINIMUM_APP_RULES,
    PROFILE_PATH,
    app_rule_count,
    main,
    problems,
    report,
    unparsable_lines,
)

#: The library half alone, in the shape `profgen` reads it: the app's own dex absent.
LIBRARY_ONLY = "HSPLa01;-><init>(I)V\nHSPLoj;->a(Lv63;Lgo1;ZLo31;)V\nLandroidx/compose/runtime/Composer;\n"


def main_activity_rules(count: int) -> tuple[str, ...]:
    """`count` hot rules, each a method of the class the launch starts in."""
    return tuple(f"HSP{MAIN_ACTIVITY}->method{index}(I)V" for index in range(count))


class AppRuleCountTest(unittest.TestCase):
    def test_a_library_rule_is_not_an_app_rule(self) -> None:
        self.assertEqual(0, app_rule_count(("HSPLandroidx/compose/runtime/ComposerUtil;",)))

    def test_an_app_rule_is_counted_with_or_without_flags(self) -> None:
        self.assertEqual(2, app_rule_count(main_activity_rules(2)))

    def test_the_extension_api_shares_the_apps_dex(self) -> None:
        self.assertEqual(1, app_rule_count(("HSPLcom/jupydroid/extension/api/SpaceServerEndpoint;",)))


class ParsingTest(unittest.TestCase):
    def test_every_shape_a_captured_rule_takes_parses(self) -> None:
        rules = (
            "HSPLcom/jupydroid/app/MainActivity;-><init>()V",
            "HSPLcom/jupydroid/app/MainActivity;->onCreate(Landroid/os/Bundle;)V",
            "SPLcom/jupydroid/app/MainActivity;->onStart()V",
            "HLcom/jupydroid/app/ui/editor/EditorState;",
            "HSPLcom/x/Y;->run()Ljava/lang/String;",
            "HSPLcom/x/Y;->bytes()[B",
            "HSPLcom/x/Y;-><clinit>()V",
        )
        self.assertEqual([], unparsable_lines(rules))

    def test_a_line_that_is_not_a_rule_is_named(self) -> None:
        self.assertEqual(["not a rule"], unparsable_lines(("HSPLcom/x/Y;->a()V", "not a rule")))

    def test_a_blank_line_is_not_a_rule_and_not_a_finding(self) -> None:
        self.assertEqual([], unparsable_lines(("", "  ", "HSPLcom/x/Y;->a()V")))


class VerdictTest(unittest.TestCase):
    def test_a_profile_of_the_libraries_alone_is_refused(self) -> None:
        named = problems(tuple(LIBRARY_ONLY.splitlines()))
        self.assertEqual(2, len(named))
        self.assertIn(MAIN_ACTIVITY, named[0])
        self.assertIn(f"{MINIMUM_APP_RULES}", named[1])

    def test_a_profile_that_states_the_launch_passes(self) -> None:
        self.assertEqual([], problems(main_activity_rules(MINIMUM_APP_RULES)))

    def test_a_main_activity_rule_below_the_floor_still_fails(self) -> None:
        self.assertEqual(1, len(problems(main_activity_rules(MINIMUM_APP_RULES - 1))))

    def test_an_unparsable_line_fails_whatever_else_the_profile_states(self) -> None:
        named = problems(main_activity_rules(MINIMUM_APP_RULES) + ("a note to myself",))
        self.assertEqual(1, len(named))
        self.assertIn("a note to myself", named[0])


class ReportTest(unittest.TestCase):
    def test_the_report_names_what_was_read(self) -> None:
        text = report(PROFILE_PATH, main_activity_rules(MINIMUM_APP_RULES), [])
        self.assertIn(f"app rules: {MINIMUM_APP_RULES}", text)
        self.assertIn("ok:", text)


class MainTest(unittest.TestCase):
    def test_a_missing_profile_fails(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            missing = pathlib.Path(tmp) / "baseline-prof.txt"
            self.assertEqual(1, main([str(missing)]))

    def test_a_passing_profile_exits_zero(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = pathlib.Path(tmp) / "baseline-prof.txt"
            path.write_text("\n".join(main_activity_rules(MINIMUM_APP_RULES)) + "\n")
            self.assertEqual(0, main([str(path)]))


class TheCommittedProfileTest(unittest.TestCase):
    def test_the_committed_profile_states_the_launch(self) -> None:
        root = pathlib.Path(__file__).resolve().parent.parent
        self.assertEqual(0, main([str(root / PROFILE_PATH)]))


if __name__ == "__main__":
    unittest.main()
