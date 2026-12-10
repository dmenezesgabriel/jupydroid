import re
import unittest

import check_gradle_hook_scope as gate

PATTERN = r"^(app/|gradle/|config/|tools/grammars/|build\.gradle\.kts$|LICENSE$|scripts/(gradle-gate|gradlew-jbr)$)"
IDS = gate.GRADLE_HOOK_IDS
ENTRY = "scripts/gradle-gate " + " ".join(gate.REQUIRED_TASKS)


def config(
    files: str | None = PATTERN,
    always_run: bool = False,
    entry: str = ENTRY,
) -> str:
    """A `.pre-commit-config.yaml` holding the Gradle hook, with the given pattern and entry."""
    row = f"      - id: {IDS[0]}\n        language: system\n        entry: {entry}\n"
    if files is not None:
        row += f"        files: '{files}'\n"
    if always_run:
        row += "        always_run: true\n"
    return "repos:\n  - repo: local\n    hooks:\n" + row


class RequiredTasksTest(unittest.TestCase):
    """One hook is one entry, and an entry is easy to trim by accident."""

    def test_the_list_still_names_what_a_past_defect_lost(self):
        """`compileDebugAndroidTestKotlin` is in it because nothing else reached `src/androidTest`, and
        `ktlintCheck` alone checked no Kotlin for months (ADR-0016)."""
        for task in (
            "ktlintCheck",
            "ktlintMainSourceSetCheck",
            ":app:detektDebugAndroidTest",
            ":app:cpd",
            ":app:lintDebug",
            ":app:testDebugUnitTest",
            ":app:compileDebugAndroidTestKotlin",
            ":detekt-rules:test",
            ":call-graph:test",
        ):
            with self.subTest(task=task):
                self.assertIn(task, gate.REQUIRED_TASKS)

    def test_a_dropped_task_is_named_with_the_task(self):
        trimmed = ENTRY.replace(" :app:cpd", "")
        (message,) = gate.missing_tasks(config(entry=trimmed))
        self.assertIn(":app:cpd", message)

    def test_a_sound_entry_has_none_missing(self):
        self.assertEqual([], gate.missing_tasks(config()))

    def test_an_entry_that_is_not_a_string_is_named(self):
        (message,) = gate.missing_tasks("repos:\n  - repo: local\n    hooks:\n      - id: gradle-gate\n")
        self.assertIn("gradle-gate", message)


class GradleInputsPatternTest(unittest.TestCase):
    def test_returns_the_pattern_the_gradle_hook_carries(self):
        self.assertEqual(PATTERN, gate.gradle_inputs_pattern(config()))

    def test_a_hook_still_marked_always_run_is_named(self):
        with self.assertRaisesRegex(ValueError, "gradle-gate.*always_run"):
            gate.gradle_inputs_pattern(config(always_run=True))

    def test_a_hook_with_no_files_pattern_is_named(self):
        with self.assertRaisesRegex(ValueError, "gradle-gate.*files"):
            gate.gradle_inputs_pattern(config(files=None))

    def test_a_missing_hook_is_named(self):
        text = config().replace("id: gradle-gate", "id: something-else")
        with self.assertRaisesRegex(ValueError, "gradle-gate"):
            gate.gradle_inputs_pattern(text)


class StrayGradleHooksTest(unittest.TestCase):
    """A second hook that starts Gradle splits the one invocation back into two clients."""

    def test_a_second_hook_running_gradle_is_named(self):
        text = config() + "      - id: extra\n        language: system\n        entry: scripts/gradlew-jbr :app:cpd\n"
        (message,) = gate.stray_gradle_hooks(text)
        self.assertIn("extra", message)

    def test_the_repository_has_one_gradle_hook(self):
        self.assertEqual([], gate.stray_gradle_hooks(gate.CONFIG.read_text(encoding="utf-8")))


class UnclassifiedTest(unittest.TestCase):
    def test_a_gradle_input_needs_no_entry_in_the_allowlist(self):
        self.assertEqual([], gate.unclassified({"app/src/main/Foo.kt", "scripts/gradlew-jbr", "LICENSE"}, PATTERN))

    def test_a_path_no_gradle_task_reads_is_allowed_by_name(self):
        self.assertEqual([], gate.unclassified({"docs/adr/0001-x.md", "scripts/run.py", ".maestro/a.yaml"}, PATTERN))

    def test_a_new_top_level_directory_must_be_classified(self):
        self.assertEqual(["newmodule/src/Foo.kt"], gate.unclassified({"newmodule/src/Foo.kt"}, PATTERN))

    def test_a_new_root_file_must_be_classified(self):
        self.assertEqual(["settings.kts"], gate.unclassified({"settings.kts", "AGENTS.md"}, PATTERN))

    def test_the_result_is_sorted_so_a_failure_reads_the_same_each_time(self):
        self.assertEqual(["b/x", "z/y"], gate.unclassified({"z/y", "b/x"}, PATTERN))


class BuildReferencesTest(unittest.TestCase):
    SCRIPT = """
        apply(from = "$rootDir/gradle/dependency-floors.gradle.kts")
        config.setFrom("$rootDir/config/detekt/detekt.yml")
        grammarDir.set(layout.projectDirectory.dir("../tools/grammars/python"))
        val sourceDirs = listOf(".", "../extension-api")
    """

    def test_reads_the_root_relative_and_module_relative_paths_the_script_names(self):
        self.assertEqual(
            {"gradle/dependency-floors.gradle.kts", "config/detekt/detekt.yml", "tools/grammars/python"},
            gate.build_script_references(self.SCRIPT),
        )

    def test_a_reference_outside_the_pattern_is_reported(self):
        script = 'val x = file("$rootDir/tools/rootfs/Dockerfile")'
        (message,) = gate.unmatched_references({"build.gradle.kts": script}, PATTERN)
        self.assertIn("tools/rootfs/Dockerfile", message)

    def test_a_reference_inside_the_pattern_is_not(self):
        script = 'apply(from = "$rootDir/gradle/x.gradle.kts")'
        self.assertEqual([], gate.unmatched_references({"app/build.gradle.kts": script}, PATTERN))

    def test_a_reference_is_reported_with_the_script_that_names_it(self):
        script = 'val x = file("$rootDir/tools/rootfs/Dockerfile")'
        (message,) = gate.unmatched_references({"extensions/ai/build.gradle.kts": script}, PATTERN)
        self.assertIn("extensions/ai/build.gradle.kts", message)


class LightDetektTasksTest(unittest.TestCase):
    """The Gradle hook must name per-compilation detekt tasks: anything else runs `--analysis-mode light`,
    which drops `RequiresAnalysisApi` rules silently and never sees `src/androidTest`."""

    def test_per_compilation_task_names_pass(self):
        entry = (
            "scripts/gradle-gate :app:detektDebug :app:detektDebugUnitTest :app:detektDebugAndroidTest"
            " :detekt-rules:detektMain :detekt-rules:detektTest"
        )
        self.assertEqual([], gate.light_detekt_tasks(config(entry=entry)))

    def test_a_nested_module_path_passes(self):
        self.assertEqual(
            [],
            gate.light_detekt_tasks(config(entry="scripts/gradle-gate :extensions:git:detektDebugUnitTest")),
        )

    def test_the_bare_aggregate_is_named(self):
        (message,) = gate.light_detekt_tasks(config(entry="scripts/gradle-gate detekt"))
        self.assertIn("detekt", message)

    def test_a_module_aggregate_is_named(self):
        (message,) = gate.light_detekt_tasks(config(entry="scripts/gradle-gate :extension-api:detekt"))
        self.assertIn(":extension-api:detekt", message)

    def test_a_source_set_task_is_named(self):
        (message,) = gate.light_detekt_tasks(config(entry="scripts/gradle-gate :app:detektMainSourceSet"))
        self.assertIn(":app:detektMainSourceSet", message)

    def test_a_baseline_task_is_named(self):
        (message,) = gate.light_detekt_tasks(config(entry="scripts/gradle-gate :app:detektBaselineDebug"))
        self.assertIn(":app:detektBaselineDebug", message)

    def test_non_detekt_tokens_and_flags_are_not_task_names(self):
        entry = "scripts/gradle-gate --build-cache :app:detektDebug config/detekt/detekt.yml"
        self.assertEqual([], gate.light_detekt_tasks(config(entry=entry)))

    def test_the_repositorys_entry_names_only_full_analysis_tasks(self):
        self.assertEqual([], gate.light_detekt_tasks(gate.CONFIG.read_text(encoding="utf-8")))


class FindProblemsTest(unittest.TestCase):
    def test_a_sound_config_and_tree_has_no_problems(self):
        self.assertEqual([], gate.find_problems(config(), {"app/src/A.kt", "docs/x.md"}, {}))

    def test_a_config_error_is_one_readable_problem_and_not_a_traceback(self):
        (problem,) = gate.find_problems(config(always_run=True), {"app/src/A.kt"}, {})
        self.assertIn("gradle-gate", problem)

    def test_a_dropped_task_is_reported_with_the_rest(self):
        problems = gate.find_problems(config(entry=ENTRY.replace(" :app:cpd", "")), {"app/src/A.kt"}, {})
        self.assertTrue(any(":app:cpd" in problem for problem in problems))

    def test_an_unclassified_file_and_an_unmatched_reference_are_both_reported(self):
        scripts = {"build.gradle.kts": 'file("$rootDir/tools/rootfs/Dockerfile")'}
        problems = gate.find_problems(config(), {"app/src/A.kt", "stray.txt"}, scripts)
        self.assertEqual(2, len(problems))
        self.assertTrue(any("stray.txt" in problem for problem in problems))
        self.assertTrue(any("tools/rootfs/Dockerfile" in problem for problem in problems))


class RealConfigTest(unittest.TestCase):
    """The pattern this repository's hooks actually carry, against paths of each kind."""

    @classmethod
    def setUpClass(cls) -> None:
        cls.pattern = re.compile(gate.gradle_inputs_pattern(gate.CONFIG.read_text(encoding="utf-8")))

    def test_every_kind_of_file_a_gradle_task_reads_runs_the_hooks(self):
        reads = [
            "app/src/main/java/com/jupydroid/app/Foo.kt",
            "app/src/test/java/com/jupydroid/app/FooTest.kt",
            "app/src/main/res/values/strings.xml",
            "app/src/main/AndroidManifest.xml",
            "app/build.gradle.kts",
            "app/gradle.lockfile",
            "extension-api/src/main/kotlin/Foo.kt",
            "extensions/ai/src/main/kotlin/Foo.kt",
            "extensions/git/build.gradle.kts",
            "build.gradle.kts",
            "settings.gradle.kts",
            "gradle.properties",
            "settings-gradle.lockfile",
            "buildscript-gradle.lockfile",
            "gradle/libs.versions.toml",
            "gradle/verification-metadata.xml",
            "gradle/dependency-floors.gradle.kts",
            "gradle/wrapper/gradle-wrapper.properties",
            "gradlew",
            "gradlew.bat",
            "config/detekt/detekt.yml",
            ".editorconfig",
            "tools/grammars/python/PythonLexer.g4",
            "LICENSE",
            "NOTICE",
            "THIRD_PARTY.md",
            "SOURCE_OFFER.md",
            "scripts/gradlew-jbr",
            "scripts/java-home.sh",
            ".pre-commit-config.yaml",
        ]
        missed = [path for path in reads if not self.pattern.search(path)]
        self.assertEqual([], missed, "a Gradle input that would skip the hooks")

    def test_what_no_gradle_task_reads_skips_them(self):
        # No `scripts/testdata/` path here: that tree is a resource root for both test source sets
        # (`app/build.gradle.kts`), so a fixture under it *is* a Gradle input and runs the hooks.
        unread = [
            "docs/adr/0001-x.md",
            "docs/backlog.md",
            "docs-site/mkdocs.yml",
            "AGENTS.md",
            "README.md",
            "scripts/check_doc_citations.py",
            "scripts/read_terminal_margin.py",
            "scripts/autopilot/run.ts",
            ".maestro/flows/x.yaml",
            ".github/workflows/ci.yml",
            ".claude/skills/tdd/SKILL.md",
            "tools/rootfs/Dockerfile",
            "package.json",
            "pyproject.toml",
            "uv.lock",
        ]
        wrongly = [path for path in unread if self.pattern.search(path)]
        self.assertEqual([], wrongly, "a file that has no Gradle effect would run the hooks")

    def test_the_repository_as_committed_has_no_problems(self):
        tracked = gate.tracked_files(gate.ROOT)
        scripts = {p: (gate.ROOT / p).read_text(encoding="utf-8") for p in tracked if p.endswith(".gradle.kts")}
        self.assertEqual([], gate.find_problems(gate.CONFIG.read_text(encoding="utf-8"), tracked, scripts))


if __name__ == "__main__":
    unittest.main()
