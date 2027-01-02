#!/usr/bin/env python3
"""Tests for the arm64 payload jobs of .github/workflows/release.yml.

The musl rootfs, the gnu interpreter payload and the patched proot build on hosted arm64 runners,
each from its own pinned inputs. They run as parallel jobs; the apk job downloads all three
artifacts. Nothing here runs a job; each test reads the workflow file and holds it to a rule the
repository already states elsewhere (ADR-0123 pins, default-deny tokens, the release no-cache rule).
"""

from __future__ import annotations

import unittest
from typing import Any

from workflow_reader import FULL_SHA, Step, triggers_of
from workflow_reader import load_workflow as read_workflow

ARM_JOBS = ("rootfs", "gnu-payload", "proot")
ROOTFS_ARTIFACT_FILES = (
    "rootfs-arm64-v8a.tzst",
    "rootfs-arm64-v8a.manifest.txt",
    "sbom-arm64-v8a.json",
)
GNU_ARTIFACT_FILES = (
    "gnu-arm64-v8a.tzst",
    "gnu-arm64-v8a.manifest.txt",
)
PROOT_ARTIFACT_FILES = (
    "proot.static",
    "proot.static.manifest.txt",
)


def load_workflow() -> dict[Any, Any]:
    return read_workflow("release.yml")


def job(name: str) -> dict[str, Any]:
    return load_workflow()["jobs"][name]


def steps_of(name: str) -> list[Step]:
    return list(job(name)["steps"])


def index_of_run(steps: list[Step], command: str) -> int:
    for position, step in enumerate(steps):
        if command in str(step.get("run", "")):
            return position
    raise AssertionError(f"no step runs {command!r}; the steps run {[s.get('run') for s in steps]!r}")


def upload_stepping(steps: list[Step], artifact: str) -> Step:
    for step in steps:
        if str(step.get("uses", "")).startswith("actions/upload-artifact@"):
            if step.get("with", {}).get("name") == artifact:
                return step
    raise AssertionError(f"no actions/upload-artifact step uploads {artifact!r}")


class ReleaseRootfsWorkflowTest(unittest.TestCase):
    def test_the_ref_is_dispatched_and_the_token_denied_by_default(self) -> None:
        workflow = load_workflow()
        self.assertIn("ref", triggers_of(workflow)["workflow_dispatch"]["inputs"])
        self.assertEqual(workflow["permissions"], {})

    def test_each_arm_job_reads_the_repository_and_nothing_else(self) -> None:
        for name in ARM_JOBS:
            with self.subTest(job=name):
                data = job(name)
                self.assertEqual(data["permissions"], {"contents": "read"})
                self.assertEqual(data["runs-on"], "ubuntu-24.04-arm")
                self.assertIsInstance(data["timeout-minutes"], int)
                self.assertEqual(data["needs"], "version")
                self.assertIn("github.repository == 'dmenezesgabriel/jupydroid'", str(data["if"]))

    def test_every_action_is_pinned_to_a_full_sha(self) -> None:
        for name in ARM_JOBS:
            used = [str(step["uses"]) for step in steps_of(name) if "uses" in step]
            self.assertTrue(used, f"{name} uses no action at all")
            unpinned = [reference for reference in used if not FULL_SHA.search(reference.split(" ")[0])]
            self.assertEqual(unpinned, [], f"{name}: expected owner/repo@<40 hex sha>, got {unpinned!r}")

    def test_no_qemu_handler_is_registered(self) -> None:
        for name in ARM_JOBS:
            for step in steps_of(name):
                for text in (str(step.get("name", "")), str(step.get("run", ""))):
                    self.assertNotIn("binfmt", text, f"qemu scaffolding survives in {step!r}")
                    self.assertNotIn("qemu", text, f"qemu scaffolding survives in {step!r}")

    def test_no_arm_job_reads_a_shared_cache(self) -> None:
        for name in ARM_JOBS:
            for step in steps_of(name):
                uses = str(step.get("uses", ""))
                self.assertFalse(uses.startswith("gradle/actions/setup-gradle@"), f"{name} must not use setup-gradle")
                if uses.startswith("dmenezesgabriel/reusable-actions/actions/setup-uv@"):
                    self.assertEqual(step["with"]["enable-cache"], "false")

    def test_the_ref_reaches_checkout_through_with_never_a_script(self) -> None:
        for name in ARM_JOBS:
            steps = steps_of(name)
            for step in steps:
                self.assertNotIn("inputs.ref", str(step.get("run", "")), f"inputs.ref interpolated into {step!r}")
            checkout = next(step for step in steps if str(step.get("uses", "")).startswith("actions/checkout@"))
            self.assertEqual(checkout["with"]["ref"], "${{ inputs.ref || github.ref }}")
            self.assertIs(checkout["with"]["persist-credentials"], False)

    def test_uv_is_verified_against_the_arm64_tarball(self) -> None:
        # setup-uv verifies one checksum against whichever tarball the runner's arch downloads.
        # On ubuntu-24.04-arm that is uv-aarch64-unknown-linux-gnu.tar.gz. The shared composite
        # resolves the per-arch checksum itself, so the job must not pass a `uv-checksum` override:
        # an x86_64 value pinned here would fail the step before uv exists.
        setup_uv = next(
            step
            for step in steps_of("rootfs")
            if str(step.get("uses", "")).startswith("dmenezesgabriel/reusable-actions/actions/setup-uv@")
        )
        self.assertNotIn("uv-checksum", setup_uv["with"])


class RootfsJobTest(unittest.TestCase):
    def test_the_sbom_is_cut_from_the_tarball_the_build_wrote(self) -> None:
        steps = steps_of("rootfs")
        self.assertLess(
            index_of_run(steps, "tools/rootfs/build.sh arm64-v8a"),
            index_of_run(steps, "tools/rootfs/sbom.sh arm64-v8a"),
        )

    def test_the_payload_gate_reads_the_musl_blob_before_the_upload(self) -> None:
        steps = steps_of("rootfs")
        gate = index_of_run(steps, "scripts/check_rootfs_payload.py")
        upload = steps.index(upload_stepping(steps, "rootfs-arm64-v8a"))
        self.assertLess(index_of_run(steps, "tools/rootfs/build.sh arm64-v8a"), gate)
        self.assertLess(gate, upload)
        self.assertIn("build/rootfs/rootfs-arm64-v8a.tzst", str(steps[gate]["run"]))

    def test_the_artifact_names_the_files_the_apk_job_consumes(self) -> None:
        upload = upload_stepping(steps_of("rootfs"), "rootfs-arm64-v8a")
        listed = str(upload["with"]["path"])
        for name in ROOTFS_ARTIFACT_FILES:
            self.assertIn(f"build/rootfs/{name}", listed)
        self.assertNotIn("gnu-arm64-v8a", listed)
        self.assertEqual(upload["with"]["if-no-files-found"], "error")


class GnuPayloadJobTest(unittest.TestCase):
    def test_it_builds_the_gnu_payload_and_gates_it_before_upload(self) -> None:
        steps = steps_of("gnu-payload")
        gate = index_of_run(steps, "scripts/check_rootfs_payload.py")
        upload = steps.index(upload_stepping(steps, "gnu-arm64-v8a"))
        self.assertLess(index_of_run(steps, "tools/rootfs/build-gnu.sh"), gate)
        self.assertLess(gate, upload)
        self.assertIn("build/rootfs/gnu-arm64-v8a.tzst", str(steps[gate]["run"]))

    def test_the_artifact_names_the_files_the_apk_job_consumes(self) -> None:
        upload = upload_stepping(steps_of("gnu-payload"), "gnu-arm64-v8a")
        listed = str(upload["with"]["path"])
        for name in GNU_ARTIFACT_FILES:
            self.assertIn(f"build/rootfs/{name}", listed)
        self.assertEqual(upload["with"]["if-no-files-found"], "error")


class ProotJobTest(unittest.TestCase):
    def test_it_builds_proot_and_uploads_its_artifact(self) -> None:
        steps = steps_of("proot")
        upload_stepping(steps, "proot-arm64-v8a")
        index_of_run(steps, "tools/proot/build.sh")

    def test_the_artifact_names_the_files_the_apk_job_consumes(self) -> None:
        upload = upload_stepping(steps_of("proot"), "proot-arm64-v8a")
        listed = str(upload["with"]["path"])
        for name in PROOT_ARTIFACT_FILES:
            self.assertIn(f"build/proot/{name}", listed)
        self.assertEqual(upload["with"]["if-no-files-found"], "error")


if __name__ == "__main__":
    unittest.main()
