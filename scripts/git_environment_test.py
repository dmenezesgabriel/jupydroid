#!/usr/bin/env python3
"""The shared git environment: a hook's `GIT_DIR` never reaches a fixture repository.

The regression below is the 2026-12-05 accident written down: a test's `git init` in a temporary
directory, run under a `GIT_DIR` inherited from `git commit`, acted on the shared repository and
left its config and refs changed.

Tests in this file.
"""

from __future__ import annotations

import os
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest import mock

from check_backlog_ship_test import _git
from git_environment import environment_without_git


class EnvironmentTest(unittest.TestCase):
    def test_every_git_variable_is_dropped_and_every_other_one_kept(self) -> None:
        filtered = environment_without_git({"GIT_DIR": "/x", "GIT_INDEX_FILE": "/y", "PATH": "/bin"})

        self.assertEqual({"PATH": "/bin"}, filtered)


class SharedRepositoryTest(unittest.TestCase):
    """A representative fixture's git calls, with GIT_DIR pointing at another repository."""

    def test_a_fixtures_git_calls_leave_the_repository_that_started_them_alone(self) -> None:
        with tempfile.TemporaryDirectory() as temporary:
            shared = Path(temporary, "shared")
            shared.mkdir()
            subprocess.run(  # noqa: S603 - a literal argv, no shell and no input
                ["git", "init", "-q", str(shared)],  # noqa: S607 - git is the PATH's own
                check=True,
                env=environment_without_git(),
            )
            config_before = (shared / ".git/config").read_bytes()
            refs_before = refs_of(shared)

            fixture = Path(temporary, "fixture")
            fixture.mkdir()
            with mock.patch.dict(os.environ, {"GIT_DIR": str(shared / ".git")}):
                _git(fixture, "init", "-q")
                _git(fixture, "config", "user.email", "t@example.org")
                _git(fixture, "config", "user.name", "T")
                (fixture / "a.txt").write_text("a")
                _git(fixture, "add", "a.txt")
                _git(fixture, "commit", "-q", "-m", "add a.txt")

            self.assertNotEqual(refs_before, refs_of(fixture), "the fixture's own repository took no commit")
            self.assertEqual(config_before, (shared / ".git/config").read_bytes())
            self.assertEqual(refs_before, refs_of(shared))


def refs_of(repository: Path) -> dict[str, bytes]:
    """Every ref file under [repository]'s `.git/refs`, by relative path and bytes."""
    refs = repository / ".git/refs"
    return {str(path.relative_to(refs)): path.read_bytes() for path in refs.rglob("*") if path.is_file()}


if __name__ == "__main__":
    unittest.main()
