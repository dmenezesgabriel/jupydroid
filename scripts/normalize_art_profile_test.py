#!/usr/bin/env python3
"""Pins `normalize_art_profile.py`: what the tablet's dump keeps, and what it loses on the way in.

Measured against `profgen bin`, the tool AGP compiles a profile with: a rule carrying the inline
cache annotation `+]Lcls;…` compiles to nothing (a 25-byte, empty profile), and so does an array
class such as `[Landroidx/compose/animation/EnterExitState;`. The plain rule beside them compiles.
"""

from __future__ import annotations

import unittest

from normalize_art_profile import baseline_rules

METHOD = "HPLcom/jupydroid/app/MainActivity;->onCreate(Landroid/os/Bundle;)V"


class BaselineRulesTest(unittest.TestCase):
    def test_the_inline_cache_annotation_comes_off_and_the_rule_stays(self) -> None:
        annotated = METHOD + "+]Landroidx/compose/runtime/Composer;Lkotlin/Unit;"
        self.assertEqual((METHOD,), baseline_rules(annotated))

    def test_an_array_class_is_not_a_class_rule(self) -> None:
        self.assertEqual((), baseline_rules("[Landroidx/compose/animation/EnterExitState;"))

    def test_a_class_rule_stays(self) -> None:
        composer = "Landroidx/compose/runtime/Composer;"
        self.assertEqual((composer,), baseline_rules(composer))

    def test_a_rule_repeated_with_two_inline_caches_is_kept_once(self) -> None:
        text = METHOD + "+]Lkotlin/Unit;\n" + METHOD + "+]Ljava/lang/Object;\n"
        self.assertEqual((METHOD,), baseline_rules(text))

    def test_the_order_the_runtime_wrote_is_kept(self) -> None:
        text = "SPLcom/b/B;->b()V\nHPLcom/a/A;->a()V\n"
        self.assertEqual(("SPLcom/b/B;->b()V", "HPLcom/a/A;->a()V"), baseline_rules(text))

    def test_blank_lines_are_not_rules(self) -> None:
        self.assertEqual((METHOD,), baseline_rules(f"\n{METHOD}\n\n"))

    def test_a_line_that_is_not_a_rule_is_kept_so_the_gate_names_it(self) -> None:
        self.assertEqual(("a note to myself",), baseline_rules("a note to myself"))


if __name__ == "__main__":
    unittest.main()
