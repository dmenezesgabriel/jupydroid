"""Properties over check_gradle_hook_scope.py: what a commit runs, for every tree it could commit.

The gate is a path rule, and a path rule is only as safe as the list it carries: a commit that touches
what Gradle reads must run the hooks, a commit that touches nothing Gradle reads must skip them, and a
new top-level name must fail the gate until somebody decides which it is (ADR-0151). Three of those
are properties of any tree, not of the paths a report happened to name, and one more is the same
question for the entry itself: a task the entry no longer names, including one whose name is a prefix
of a longer task still named, stops checking while the hook still reports that it passed (ADR-0016).

The generator writes a tree of paths whose kind it knows, so the oracle is what was drawn.
"""

from __future__ import annotations

import unittest

import check_gradle_hook_scope as gate
from hypothesis import strategies as st
from property_runs import runs

#: The pattern this repository's hooks actually carry: the object the gate exists to keep honest.
PATTERN = gate.gradle_inputs_pattern(gate.CONFIG.read_text(encoding="utf-8"))

#: Paths a Gradle task reads, one per kind the pattern names.
INPUTS = (
    "app/src/main/java/com/jupydroid/app/Foo.kt",
    "app/src/test/java/com/jupydroid/app/FooTest.kt",
    "app/src/main/res/values/strings.xml",
    "extension-api/src/main/kotlin/Foo.kt",
    "extensions/ai/src/main/kotlin/Foo.kt",
    "detekt-rules/src/main/kotlin/Foo.kt",
    "call-graph/src/main/kotlin/Foo.kt",
    "gradle/libs.versions.toml",
    "gradle/verification-metadata.xml",
    "config/detekt/detekt.yml",
    "tools/grammars/python/PythonLexer.g4",
    "build.gradle.kts",
    "settings.gradle.kts",
    "gradle.properties",
    "gradlew",
    "LICENSE",
    ".editorconfig",
    ".pre-commit-config.yaml",
    "scripts/gradlew-jbr",
    "scripts/java-home.sh",
)

#: Paths no Gradle task reads, each named in [gate.NOT_GRADLE_INPUTS] with the reason.
NAMED = (
    "docs/adr/0001-x.md",
    "docs/backlog.md",
    ".maestro/flows/x.yaml",
    ".github/workflows/ci.yml",
    ".claude/skills/tdd/SKILL.md",
    "docs-site/mkdocs.yml",
    "AGENTS.md",
    "README.md",
    "package.json",
    "pyproject.toml",
    "uv.lock",
    "scripts/check_doc_citations.py",
    "tools/rootfs/Dockerfile",
    "commitlint.config.mjs",
)

#: Top-level names neither the pattern nor the allowlist holds: a module, a fixture tree, or a typo.
INVENTED_NAMES = ("newmodule", "assets", "fixtures", "notebooks", "samples", "docsx", "vendor", "appx")

INVENTED_FILES = ("a.kt", "README.md", "x.json", "settings.kts")

#: Repository paths a build script may read, and whether the pattern covers each.
REFERENCES = (
    ("gradle/dependency-floors.gradle.kts", True),
    ("config/detekt/detekt.yml", True),
    ("tools/grammars/python", True),
    ("app/src/main", True),
    ("tools/rootfs/Dockerfile", False),
    ("docs/architecture.md", False),
    (".maestro/fixtures/a.ipynb", False),
)

#: The spellings a build script uses for a path outside its own module.
SPELLINGS = (
    'file("$rootDir/{path}")',
    'apply(from = "$rootDir/{path}")',
    'config.setFrom("$rootDir/{path}")',
    'layout.projectDirectory.dir("../{path}")',
    'val source = "$rootDir/{path}"',
)

#: Flags a gate entry may carry beside the tasks.
FLAGS = ("--continue", "--build-cache", "--max-workers 4", "--no-daemon")


def _invented() -> st.SearchStrategy[tuple[str, bool]]:
    """A path under a top-level name nobody has decided about, which the gate must report."""
    return st.builds(
        lambda name, name_file: (f"{name}/{name_file}", True),
        st.sampled_from(INVENTED_NAMES),
        st.sampled_from(INVENTED_FILES),
    )


def _tracked_path() -> st.SearchStrategy[tuple[str, bool]]:
    """A tracked path and whether this gate must report it: a Gradle input, a named non-input, or neither."""
    return st.one_of(st.sampled_from([(path, False) for path in INPUTS + NAMED]), _invented())


def _spelling() -> st.SearchStrategy[tuple[str, str, bool]]:
    """One line naming a path, the path it names, and whether the pattern covers that path."""
    return st.builds(
        lambda spelling, reference: (spelling.format(path=reference[0]), reference[0], reference[1]),
        st.sampled_from(SPELLINGS),
        st.sampled_from(REFERENCES),
    )


def _config(entry: str) -> str:
    """A `.pre-commit-config.yaml` holding the Gradle hook with this entry."""
    return (
        "repos:\n"
        "  - repo: local\n"
        "    hooks:\n"
        "      - id: gradle-gate\n"
        "        language: system\n"
        f"        entry: {entry}\n"
        "        files: '^app/'\n"
    )


class ClassificationTest(unittest.TestCase):
    """A tree is classified by the policy the config states, and a name nobody decided about fails it."""

    @runs(st.lists(_tracked_path(), min_size=1, max_size=6))
    def test_every_tracked_path_is_reported_exactly_when_nothing_claims_it(self, paths: list[tuple[str, bool]]) -> None:
        expected = sorted(path for path, reported in paths if reported)

        self.assertEqual(expected, gate.unclassified([path for path, _ in paths], PATTERN))


class BuildReferenceTest(unittest.TestCase):
    """What a build script reads is found wherever the script spells it, and reported when uncovered."""

    @runs(st.lists(_spelling(), min_size=1, max_size=4))
    def test_every_reference_is_extracted_and_the_uncovered_ones_are_reported(
        self, references: list[tuple[str, str, bool]]
    ) -> None:
        script = "build.gradle.kts"
        text = "\n".join(line for line, _, _ in references)
        paths = {path for _, path, _ in references}
        uncovered = {path for _, path, covered in references if not covered}

        self.assertEqual(paths, gate.build_script_references(text), f"references in {text!r}")
        problems = gate.unmatched_references({script: text}, PATTERN)
        self.assertEqual(len(uncovered), len(problems), f"problems of {text!r}: {problems}")
        for path in uncovered:
            self.assertTrue(any(path in problem for problem in problems), f"{path} missing from {problems}")
        for problem in problems:
            self.assertIn(script, problem, f"{problem} does not name the script")


class MissingTaskTest(unittest.TestCase):
    """Every task the entry must name is a token, so a longer task never stands in for a dropped one."""

    @runs(
        st.lists(st.sampled_from(gate.REQUIRED_TASKS), unique=True, min_size=1, max_size=4),
        st.lists(st.sampled_from(FLAGS), max_size=2),
    )
    def test_a_dropped_task_is_named_even_when_a_longer_task_carries_its_name(
        self, dropped: list[str], flags: list[str]
    ) -> None:
        kept = [task for task in gate.REQUIRED_TASKS if task not in dropped]
        entry = " ".join(["scripts/gradle-gate", *kept, *flags])

        problems = gate.missing_tasks(_config(entry))

        named = {task for task in gate.REQUIRED_TASKS if any(f"names {task}:" in problem for problem in problems)}
        self.assertEqual(set(dropped), named, f"missing tasks of {entry!r}")


if __name__ == "__main__":
    unittest.main()
