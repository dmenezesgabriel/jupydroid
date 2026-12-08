#!/usr/bin/env python3
"""The Gradle gate runs when a Gradle input is committed, in one invocation, with every task named.

The five Gradle gate groups (ktlint, detekt, cpd, Android Lint, unit tests with the `androidTest` compile) cost
about 2 minutes, 3.5 CPU-minutes and 1 GB per run, and they used to run on every commit (`always_run`). 214 of
the last 300 commits touched no file Gradle reads (ADR-0151), so one hook carries one `files` pattern, and a
commit that matches none of it skips it. CI still runs the hook with `--all-files`, which is the witness a path
rule needs.

They were five hooks until one commit started five Gradle clients at once: 9 min 41 s of wall time and 23 min
of CPU for a Kotlin-touching commit on this host. One hook now calls `scripts/gradle-gate`, which makes one
invocation with `--continue` and `--max-workers` at half the cores.

A path rule is only as safe as its list, and a list nobody checks goes stale the day someone adds a file. So
this gate fails closed, the way `check_doc_citations.py` does for a file type with no scanner:

- the Gradle hook must carry one `files` pattern and must not keep `always_run`, and no other hook may start
  Gradle, which would split the one invocation back up;
- the entry must name every task in [REQUIRED_TASKS]: a merged entry is easy to trim by accident, and a
  dropped task stops checking while the hook still reports "Passed" (ADR-0016's failure mode);
- it may name only per-compilation detekt tasks: the `detekt` aggregate and the `*SourceSet` tasks run
  `--analysis-mode light`, which drops `RequiresAnalysisApi` rules without a word, and no light task reads
  `src/androidTest`;
- every tracked file must either match that pattern or be named in [NOT_GRADLE_INPUTS] with the reason no
  Gradle task reads it, so a new module or a new root file cannot arrive unclassified;
- every path a Gradle build script names outside its own module (`$rootDir/...`, `dir("../...")`) must
  match the pattern, so a build that starts reading a new directory fails here until the pattern says so.

Usage:
    scripts/check_gradle_hook_scope.py

Tests in check_gradle_hook_scope_test.py.
"""

from __future__ import annotations

import re
import sys
from collections.abc import Iterable
from pathlib import Path

import yaml
from check_markdown_links import tracked_files

ROOT = Path(__file__).resolve().parent.parent
CONFIG = ROOT / ".pre-commit-config.yaml"

GRADLE_HOOK_IDS = ("gradle-gate",)

#: Every task the gate must run, in the order `.pre-commit-config.yaml` names them. A merged hook is one
#: entry, and an entry loses a task silently: `ktlintCheck` alone checked no Kotlin for months and
#: `compileDebugAndroidTestKotlin` was reached by nothing until each was named (ADR-0016). Spelled per module
#: because an unqualified task runs wherever it exists, and says nothing about a module that does not have it.
REQUIRED_TASKS: tuple[str, ...] = (
    "ktlintCheck",
    "ktlintMainSourceSetCheck",
    "ktlintTestSourceSetCheck",
    "ktlintAndroidTestSourceSetCheck",
    ":extension-api:ktlintMainSourceSetCheck",
    ":extension-api:ktlintTestSourceSetCheck",
    ":extensions:git:ktlintMainSourceSetCheck",
    ":extensions:git:ktlintTestSourceSetCheck",
    ":extensions:ai:ktlintMainSourceSetCheck",
    ":extensions:ai:ktlintTestSourceSetCheck",
    ":detekt-rules:ktlintMainSourceSetCheck",
    ":detekt-rules:ktlintTestSourceSetCheck",
    ":call-graph:ktlintMainSourceSetCheck",
    ":call-graph:ktlintTestSourceSetCheck",
    ":app:detektDebug",
    ":app:detektDebugUnitTest",
    ":app:detektDebugAndroidTest",
    ":extension-api:detektDebug",
    ":extension-api:detektDebugUnitTest",
    ":extensions:git:detektDebug",
    ":extensions:git:detektDebugUnitTest",
    ":extensions:ai:detektDebug",
    ":extensions:ai:detektDebugUnitTest",
    ":detekt-rules:detektMain",
    ":detekt-rules:detektTest",
    ":call-graph:detektMain",
    ":call-graph:detektTest",
    ":app:cpd",
    ":app:lintDebug",
    ":extension-api:lintDebug",
    ":extensions:git:lintDebug",
    ":extensions:ai:lintDebug",
    ":app:testDebugUnitTest",
    ":app:compileDebugAndroidTestKotlin",
    ":extension-api:testDebugUnitTest",
    ":extensions:git:testDebugUnitTest",
    ":extensions:ai:testDebugUnitTest",
    ":detekt-rules:test",
    ":call-graph:test",
)

#: A tracked path no Gradle task reads, with the reason. A directory ends in `/`; anything else is one file.
#: Matched only when the hook's pattern does not already claim the path, so `scripts/gradlew-jbr` and
#: `tools/grammars/` stay inputs although `scripts/` and `tools/` are listed.
NOT_GRADLE_INPUTS: tuple[tuple[str, str], ...] = (
    (".github/", "workflows, Dependabot and templates: read by GitHub"),
    (".maestro/", "device flows and fixtures: read by Maestro on a device"),
    (".claude/", "agent skills and settings: read by agents"),
    ("docs/", "documentation"),
    ("docs-site/", "the user documentation site: read by MkDocs, never by Gradle"),
    ("scripts/", "host tooling and device drivers; the three wrappers the hook calls match the pattern first"),
    ("tools/", "rootfs and grammar tooling; the vendored grammar the build reads matches the pattern first"),
    (".gitignore", "git"),
    (".gitleaks.toml", "gitleaks' rules for the Security workflow's scan of the history"),
    (".npmrc", "npm's settings for the commit tooling"),
    (".python-version", "the host's Python"),
    (".shellcheckrc", "ShellCheck"),
    ("AGENTS.md", "documentation"),
    ("CHANGELOG.md", "documentation"),
    ("CODE_OF_CONDUCT.md", "documentation"),
    ("CONTRIBUTING.md", "documentation"),
    ("README.md", "documentation"),
    ("SECURITY.md", "documentation"),
    ("commitizen.config.test.mjs", "the commit tooling's test"),
    ("commitlint.config.mjs", "the commit tooling"),
    ("commitlint.config.test.mjs", "the commit tooling's test"),
    ("npmrc.test.mjs", "the commit tooling's test"),
    ("osv-scanner.toml", "osv-scanner's rules for the Security workflow's lockfile scan"),
    ("package-lock.json", "the commit tooling's lock"),
    ("package.json", "the commit tooling"),
    ("prompt-execution.md", "the execution session's prompt"),
    ("pyproject.toml", "the host's Python tooling"),
    ("uv.lock", "the host's Python lock"),
)

#: `$rootDir/<path>` in a Kotlin build script, and `layout.projectDirectory.dir("../<path>")`; every module sits
#: one level below the root, so `../<path>` is `<path>` from the root.
ROOT_DIR_REFERENCE = re.compile(r'\$rootDir/([^"\s)]+)')
MODULE_RELATIVE_REFERENCE = re.compile(r'projectDirectory\.dir\("\.\./([^"]+)"\)')


def _hooks_by_id(config_text: str) -> dict[str, dict[str, object]]:
    document = yaml.safe_load(config_text)
    hooks: dict[str, dict[str, object]] = {}
    for repo in document["repos"]:
        for hook in repo["hooks"]:
            hooks[str(hook["id"])] = hook
    return hooks


def gradle_inputs_pattern(config_text: str) -> str:
    """The `files` pattern the Gradle hook carries, or why it carries none.

    ```
    gradle_inputs_pattern(CONFIG.read_text())  # r"^(app/|extension-api/|...)"
    ```

    Args:
        config_text: the contents of `.pre-commit-config.yaml`.

    Returns:
        The pattern, as pre-commit applies it with `re.search` to a path relative to the root.

    Raises:
        ValueError: the hook is missing, has no `files`, or still has `always_run`.
    """
    hooks = _hooks_by_id(config_text)
    for hook_id in GRADLE_HOOK_IDS:
        if hook_id not in hooks:
            raise ValueError(f"hook {hook_id!r} is not in .pre-commit-config.yaml; expected {GRADLE_HOOK_IDS}")
        hook = hooks[hook_id]
        if hook.get("always_run"):
            raise ValueError(f"hook {hook_id!r} still has always_run: true; expected a `files` pattern instead")
        if not isinstance(hook.get("files"), str):
            raise ValueError(f"hook {hook_id!r} has no `files` pattern: got {hook.get('files')!r}, expected a string")
        return str(hook["files"])
    raise ValueError(f"no hook of {GRADLE_HOOK_IDS} is configured")


def missing_tasks(config_text: str) -> list[str]:
    """One message per gate task the Gradle hook's entry no longer names.

    ```
    missing_tasks(CONFIG.read_text())   # [] - the entry names every task
    ```

    Args:
        config_text: the contents of `.pre-commit-config.yaml`.

    Returns:
        The messages; empty when every [REQUIRED_TASKS] task is named.
    """
    entry = _hooks_by_id(config_text).get(GRADLE_HOOK_IDS[0], {}).get("entry")
    if not isinstance(entry, str):
        return [f"hook {GRADLE_HOOK_IDS[0]!r} has no `entry`; expected every gate task named"]
    named = set(entry.split())
    return [
        f"the {GRADLE_HOOK_IDS[0]} hook no longer names {task}: a dropped task stops checking while the"
        " hook still passes (ADR-0016)"
        for task in REQUIRED_TASKS
        if task not in named
    ]


def stray_gradle_hooks(config_text: str) -> list[str]:
    """One message per hook that starts Gradle besides the gate's, which splits the invocation again.

    ```
    stray_gradle_hooks(CONFIG.read_text())   # [] - one hook runs Gradle
    ```

    Args:
        config_text: the contents of `.pre-commit-config.yaml`.

    Returns:
        The messages; empty when [GRADLE_HOOK_IDS] is the only hook naming a Gradle entry point.
    """
    return [
        f"hook {hook_id!r} runs Gradle too; every gate task belongs to {GRADLE_HOOK_IDS[0]}'s one invocation"
        for hook_id, hook in _hooks_by_id(config_text).items()
        if hook_id not in GRADLE_HOOK_IDS
        and isinstance(hook.get("entry"), str)
        and ("gradle-gate" in str(hook["entry"]) or "gradlew-jbr" in str(hook["entry"]))
    ]


def unclassified(tracked: Iterable[str], pattern: str) -> list[str]:
    """Tracked paths that neither match the Gradle pattern nor are named in [NOT_GRADLE_INPUTS].

    Args:
        tracked: repository-relative paths with `/` separators.
        pattern: the shared `files` pattern.

    Returns:
        The paths nobody has decided about, sorted.
    """
    inputs = re.compile(pattern)
    return sorted(
        path
        for path in tracked
        if not inputs.search(path)
        and not any(path.startswith(name) if name.endswith("/") else path == name for name, _ in NOT_GRADLE_INPUTS)
    )


def build_script_references(script_text: str) -> set[str]:
    """The repository paths a Kotlin build script names outside its own module.

    Args:
        script_text: the contents of one `*.gradle.kts`.

    Returns:
        Root-relative paths, from `$rootDir/<path>` and `projectDirectory.dir("../<path>")`.
    """
    return set(ROOT_DIR_REFERENCE.findall(script_text)) | set(MODULE_RELATIVE_REFERENCE.findall(script_text))


def unmatched_references(scripts: dict[str, str], pattern: str) -> list[str]:
    """One message per path a build script reads that the Gradle pattern would not match.

    Args:
        scripts: repository-relative path of each build script to its contents.
        pattern: the shared `files` pattern.

    Returns:
        Messages naming the script and the path, sorted; empty when the pattern covers every reference.
    """
    inputs = re.compile(pattern)
    return sorted(
        f"{script} names {reference}, which the Gradle hooks' files pattern does not match"
        for script, text in scripts.items()
        for reference in build_script_references(text)
        if not inputs.search(reference)
    )


#: A Gradle-task token that runs detekt: an optional `:module:` prefix plus a name starting with
#: `detekt`. `config/detekt/detekt.yml` cannot match — `/` is not in a segment — and a flag like
#: `--build-cache` never starts a segment with `detekt`.
DETEKT_TASK_TOKEN = re.compile(r"(?::[\w-]+)*:?detekt[\w-]*\Z")

#: The per-compilation tasks, the only ones that run `full` analysis with the compilation's
#: classpath: `detektDebug`/`detektDebugUnitTest`/`detektDebugAndroidTest` on Android modules and
#: `detektMain`/`detektTest` on JVM ones. A baseline task generates rather than checks, so it is
#: refused here too.
FULL_DETEKT_TASK = re.compile(r"(?::[\w-]+)+:detekt(?:Debug|DebugUnitTest|DebugAndroidTest|Main|Test)\Z")


def light_detekt_tasks(config_text: str) -> list[str]:
    """One message per detekt task in the Gradle hook's entry that is not a per-compilation task.

    Args:
        config_text: the contents of `.pre-commit-config.yaml`.

    Returns:
        Messages naming the offending tokens; empty when the entry names only full-analysis tasks.
    """
    entry = _hooks_by_id(config_text).get(GRADLE_HOOK_IDS[0], {}).get("entry")
    if not isinstance(entry, str):
        return [f"hook {GRADLE_HOOK_IDS[0]!r} has no `entry`; expected the per-compilation tasks"]
    return [
        f"the {GRADLE_HOOK_IDS[0]} hook names {token!r}: only per-compilation tasks run full analysis - "
        "an aggregate or *SourceSet task runs light, dropping RequiresAnalysisApi rules "
        "and never seeing src/androidTest"
        for token in entry.split()
        if DETEKT_TASK_TOKEN.fullmatch(token) and not FULL_DETEKT_TASK.fullmatch(token)
    ]


def find_problems(config_text: str, tracked: Iterable[str], scripts: dict[str, str]) -> list[str]:
    """Everything this gate refuses, as messages: a bad config, an unclassified file, an unmatched reference.

    Args:
        config_text: the contents of `.pre-commit-config.yaml`.
        tracked: repository-relative tracked paths.
        scripts: repository-relative path of each Gradle build script to its contents.

    Returns:
        The messages; empty when the hooks' pattern is shared, complete and covers what the build reads.
    """
    try:
        pattern = gradle_inputs_pattern(config_text)
    except ValueError as error:
        return [str(error)]
    unknown = [
        f"{path}: tracked, and neither a Gradle input nor in NOT_GRADLE_INPUTS"
        for path in unclassified(tracked, pattern)
    ]
    return (
        unknown
        + unmatched_references(scripts, pattern)
        + light_detekt_tasks(config_text)
        + missing_tasks(config_text)
        + stray_gradle_hooks(config_text)
    )


def main() -> int:
    tracked = tracked_files(ROOT)
    scripts = {
        path: (ROOT / path).read_text(encoding="utf-8") for path in sorted(tracked) if path.endswith(".gradle.kts")
    }
    problems = find_problems(CONFIG.read_text(encoding="utf-8"), tracked, scripts)
    for problem in problems:
        print(problem)
    if problems:
        print(
            f"\n{len(problems)} problem(s). Decide each one: extend the files pattern or NOT_GRADLE_INPUTS (ADR-0151)."
        )
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
