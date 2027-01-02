#!/usr/bin/env python3
"""Tests for how the rootfs image is based and how its advisories are scanned.

Alpine's published base images lag its package repository: on 2026-11-16 every tag held `zlib 1.3.2-r1` while
`v3.23/main` had `1.4-r0`, built 2026-11-06. So the base alone cannot carry a fixed library, and a scan of the bare
base would stay red however the Dockerfile moved. Each test reads a file and holds it to the contract its comment
states.
"""

from __future__ import annotations

import json
import re
import unittest
from pathlib import Path
from typing import Any

import yaml

REPO_ROOT = Path(__file__).resolve().parent.parent
DOCKERFILE = REPO_ROOT / "tools" / "rootfs" / "Dockerfile"
SECURITY_WORKFLOW = REPO_ROOT / ".github" / "workflows" / "security-images.yml"
ALPINE_FROM = re.compile(r"^FROM (alpine:3\.23@sha256:[0-9a-f]{64})(?: AS \S+)?$", re.MULTILINE)
ANY_FROM = re.compile(r"^FROM (\S+)", re.MULTILINE)


def final_stage_of(dockerfile: str) -> str:
    """Returns the text after the last `FROM`, the stage whose filesystem ships.

    Example:
        >>> final_stage_of("FROM a\\nRUN x\\nFROM b\\nRUN y")
        ' b\\nRUN y'

    Raises:
        AssertionError: the text has no `FROM` line.
    """
    parts = re.split(r"^FROM", dockerfile, flags=re.MULTILINE)
    if len(parts) < 2:
        raise AssertionError(f"expected a Dockerfile with a FROM line, got {dockerfile[:80]!r}")
    return parts[-1]


def grype_job() -> dict[str, Any]:
    """Returns the `grype` job of the security workflow.

    Raises:
        AssertionError: the workflow has no `grype` job.
    """
    loaded: dict[str, Any] = yaml.safe_load(SECURITY_WORKFLOW.read_text(encoding="utf-8"))
    job: dict[str, Any] | None = loaded.get("jobs", {}).get("grype")
    if job is None:
        raise AssertionError(
            f"{SECURITY_WORKFLOW} must define a `grype` job, jobs are {list(loaded.get('jobs', {}))!r}"
        )
    return job


def grype_job_text() -> str:
    """Returns the `grype` job as one unwrapped JSON string, for a search over every key and value."""
    return json.dumps(grype_job())


class RootfsBaseTest(unittest.TestCase):
    def test_every_stage_starts_from_the_same_alpine_3_23_digest(self) -> None:
        text = DOCKERFILE.read_text(encoding="utf-8")
        bases = ANY_FROM.findall(text)
        self.assertEqual(3, len(bases), f"expected three FROM lines, found {bases!r}")
        pinned = ALPINE_FROM.findall(text)
        self.assertEqual(bases, pinned, f"every FROM must be alpine:3.23@sha256:<64 hex>, found {bases!r}")
        self.assertEqual(1, len(set(pinned)), f"the three stages must share one digest, found {pinned!r}")

    def test_the_shipped_stage_installs_zlib_at_one_exact_version(self) -> None:
        # A bare `apk upgrade` would pass today and ship a different library tomorrow; an exact pin makes the
        # build fail the day the repository drops that version, instead of shipping what it has then.
        installs = re.findall(r"apk add --no-cache[^\n\\]*(?:\\\n[^\n\\]*)*", final_stage_of(DOCKERFILE.read_text()))
        pinned = [token for line in installs for token in line.split() if token.startswith("zlib=")]
        self.assertEqual(1, len(pinned), f"expected `zlib=<version>` in the final stage's apk add, found {installs!r}")
        self.assertRegex(pinned[0], r"^zlib=\d[\w.]*-r\d+$")

    def test_the_shipped_stage_pins_the_busybox_packages_at_one_exact_version(self) -> None:
        # CVE-2026-140044 is fixed in busybox 1.37.0-r31, which the pinned base digest predates. The three
        # subpackages are one source build, so a pin that lets them drift apart names a tree Alpine never
        # produced; the same rule as zlib holds, because no advisory is waived.
        packages = ("busybox", "busybox-binsh", "ssl_client")
        installs = re.findall(r"apk add --no-cache[^\n\\]*(?:\\\n[^\n\\]*)*", final_stage_of(DOCKERFILE.read_text()))
        pinned: dict[str, list[str]] = {package: [] for package in packages}
        for line in installs:
            for token in line.split():
                for package in packages:
                    if token.startswith(f"{package}="):
                        pinned[package].append(token)
        for package, tokens in pinned.items():
            self.assertEqual(
                1, len(tokens), f"expected `{package}=<version>` in the final stage's apk add, found {installs!r}"
            )
            self.assertRegex(tokens[0], rf"^{package}=\d[\w.]*-r\d+$")
        versions = {tokens[0].split("=", 1)[1] for tokens in pinned.values()}
        self.assertEqual(1, len(versions), f"the busybox subpackages are one build; found versions {versions!r}")


class BusyboxSourceTest(unittest.TestCase):
    def test_the_busybox_source_falls_back_to_alpines_mirror_under_one_checksum(self) -> None:
        # On 2026-12-06 two grype runs on main failed before scanning: GitHub's runner timed out
        # connecting to busybox.net (140.211.167.122) while the site answered elsewhere. Alpine's
        # distfiles serves the byte-identical archive, so a second source changes no shipped byte
        # as long as one pinned sha256 checks whichever source answered.
        dockerfile = DOCKERFILE.read_text(encoding="utf-8")
        sources = re.findall(r"https://\S+/busybox-1\.37\.0\.tar\.bz2", dockerfile)
        self.assertEqual(
            [
                "https://busybox.net/downloads/busybox-1.37.0.tar.bz2",
                "https://distfiles.alpinelinux.org/distfiles/v3.23/busybox-1.37.0.tar.bz2",
            ],
            sources,
            f"expected busybox.net first and Alpine's distfiles second, found {sources!r}",
        )
        sums = set(re.findall(r"\b([0-9a-f]{64})\s+/tmp/busybox\.tar\.bz2", dockerfile))
        self.assertEqual({"3311dff32e746499f4df0d5df04d7eb396382d7e108bb9250e7b519b837043a4"}, sums)


class RootfsScanTest(unittest.TestCase):
    def test_grype_scans_the_image_built_from_the_dockerfile_and_not_the_bare_base(self) -> None:
        # The build and the scan are the shared workflow's; this repository's part is to point it at the
        # rootfs Dockerfile, so the job is held to calling that workflow with that Dockerfile and context.
        job = grype_job()
        self.assertRegex(
            job.get("uses", ""),
            r"^dmenezesgabriel/reusable-actions/\.github/workflows/security-container\.yml@[0-9a-f]{40}$",
            "the grype job must call the shared container scan, pinned by full SHA",
        )
        inputs = job.get("with", {})
        self.assertEqual("tools/rootfs/Dockerfile", inputs.get("dockerfile"))
        self.assertEqual("tools/rootfs", inputs.get("context"))
        self.assertNotIn("registry:", grype_job_text(), "a scan of the bare base cannot pass while the base lags")

    def test_grype_keeps_the_workflows_medium_threshold_for_fixed_advisories(self) -> None:
        # `--fail-on` is the one dial that would quietly waive advisories, so a raised threshold is refused.
        threshold = grype_job().get("with", {}).get("fail_on", "medium")
        self.assertIn(
            threshold, {"negligible", "low", "medium"}, f"fail_on must not exceed medium, found {threshold!r}"
        )

    def test_grype_has_no_waiver_for_any_advisory(self) -> None:
        job = grype_job_text()
        for waiver in ("--ignore", "--vex", "--config", "ignore:"):
            self.assertNotIn(waiver, job, f"the grype job must waive no advisory, found {waiver!r}")
        configs = [path.name for path in REPO_ROOT.glob(".grype*")]
        self.assertEqual([], configs, f"a grype config file would hold a waiver, found {configs!r}")


if __name__ == "__main__":
    unittest.main()
