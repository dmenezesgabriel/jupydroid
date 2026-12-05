#!/usr/bin/env python3
"""Tests for the Gradle guard that refuses `connected*AndroidTest` on physical devices.

Gradle is not run here: `python-gate` in CI runs without Java or Android SDK. These tests pin
the wiring in `app/build.gradle.kts`, `gradle/physical-device-guard.gradle.kts`, and the
documentation so the guard cannot silently detach or be contradicted by the repo's own runbooks.
The live Gradle task is verified directly with `scripts/gradlew-jbr` against a stub `adb`.
"""

from __future__ import annotations

import re
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
APP_BUILD = ROOT / "app" / "build.gradle.kts"
GUARD_SCRIPT = ROOT / "gradle" / "physical-device-guard.gradle.kts"
AGENTS_DOC = ROOT / "AGENTS.md"
CROSS_CUTTING_DOC = ROOT / "docs" / "architecture" / "cross-cutting.md"


class PhysicalDeviceGuardConfigTest(unittest.TestCase):
    def test_app_build_applies_the_physical_device_guard(self) -> None:
        script = APP_BUILD.read_text(encoding="utf-8")
        self.assertIn('apply(from = "$rootDir/gradle/physical-device-guard.gradle.kts")', script)

    def test_guard_wires_every_connected_android_test_task(self) -> None:
        self.assertTrue(GUARD_SCRIPT.is_file(), f"missing {GUARD_SCRIPT}")
        script = GUARD_SCRIPT.read_text(encoding="utf-8")
        self.assertIn("refuseConnectedTestOnPhysicalDevice", script)
        self.assertIn('startsWith("connected")', script)
        self.assertIn('endsWith("AndroidTest")', script)
        self.assertIn("dependsOn(refuseConnectedTestOnPhysicalDevice)", script)

    def test_guard_filters_out_emulators_and_offers_explicit_opt_in(self) -> None:
        script = GUARD_SCRIPT.read_text(encoding="utf-8")
        self.assertIn('startsWith("emulator-")', script)
        self.assertIn("allowConnectedOnPhysicalDevice", script)
        self.assertIn("scripts/instrumented-suite-driver.sh", script)

    def test_docs_do_not_prescribe_connected_debug_android_test_as_the_standard_runner(self) -> None:
        agents = AGENTS_DOC.read_text(encoding="utf-8")
        self.assertIsNone(
            re.search(r"Run with `\./gradlew :app:connectedDebugAndroidTest`", agents),
            "AGENTS.md must point instrumented runs to scripts/instrumented-suite-driver.sh (ADR-0159)",
        )
        self.assertIsNone(
            re.search(r"devjob \./gradlew connectedDebugAndroidTest", agents),
            "AGENTS.md command block must not prescribe connectedDebugAndroidTest",
        )
        cross_cutting = CROSS_CUTTING_DOC.read_text(encoding="utf-8")
        self.assertIsNone(
            re.search(r"\|\s*Instrumented\s*\|\s*`:app:connectedDebugAndroidTest`\s*\|", cross_cutting),
            "cross-cutting.md testing table must point instrumented runs to scripts/instrumented-suite-driver.sh",
        )


if __name__ == "__main__":
    unittest.main()
