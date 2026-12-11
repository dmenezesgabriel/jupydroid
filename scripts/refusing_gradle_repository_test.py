#!/usr/bin/env python3
"""Tests for the local repository that refuses and the fixture build pointed at it.

No Gradle here: these pin what the replay hands Gradle — the 429s, the files a plugin resolution asks
for, and the two repositories the fixture names. What Gradle then does with them is measured by
`check_gradle_repository_failover.py` itself, as a CI step.
"""

from __future__ import annotations

import http.client
import tempfile
import unittest
from pathlib import Path

from refusing_gradle_repository import (
    PLUGIN_VERSION,
    REFUSAL_STATUS,
    WINDOW_THAT_NEVER_ENDS,
    ServingRepository,
    plugin_files,
    write_fixture,
)


class ServingRepositoryTest(unittest.TestCase):
    def _get(self, port: int, path: str) -> tuple[int, bytes]:
        connection = http.client.HTTPConnection("127.0.0.1", port, timeout=5)
        try:
            connection.request("GET", path)
            response = connection.getresponse()
            return response.status, response.read()
        finally:
            connection.close()

    def test_a_refusing_repository_answers_429_then_serves(self) -> None:
        with ServingRepository({"/primary/probe.pom": b"<project/>"}, 0.3) as repository:
            refused, _ = self._get(repository.port, "/primary/probe.pom")
            self.assertEqual(refused, REFUSAL_STATUS)
            self.assertEqual(len(repository.served), 1)

    def test_an_open_repository_serves_its_file(self) -> None:
        with ServingRepository({"/fallback/probe.pom": b"<project/>"}, 0.0) as repository:
            status, body = self._get(repository.port, "/fallback/probe.pom")
        self.assertEqual((status, body), (200, b"<project/>"))

    def test_an_unknown_path_is_a_404(self) -> None:
        with ServingRepository({}, 0.0) as repository:
            status, _ = self._get(repository.port, "/fallback/missing.pom")
        self.assertEqual(status, 404)

    def test_a_window_that_never_ends_keeps_refusing(self) -> None:
        with ServingRepository({"//probe.pom": b"<project/>"}, WINDOW_THAT_NEVER_ENDS) as repository:
            statuses = {self._get(repository.port, "/probe.pom")[0] for _ in range(3)}
        self.assertEqual(statuses, {REFUSAL_STATUS})


class PluginFilesTest(unittest.TestCase):
    def test_the_marker_and_its_implementation_are_served(self) -> None:
        files = plugin_files("primary", "probe")
        self.assertIn("/primary/com/example/probe/1.0/probe-1.0.pom", files)
        self.assertIn("/primary/com/example/probe/1.0/probe-1.0.jar", files)
        marker = f"/primary/com/example/com.example.probe.gradle.plugin/{PLUGIN_VERSION}/"
        self.assertIn(marker, "".join(files))
        self.assertIn(
            b"<artifactId>probe</artifactId>", files[f"{marker}com.example.probe.gradle.plugin-{PLUGIN_VERSION}.pom"]
        )

    def test_the_mount_is_what_separates_two_repositories(self) -> None:
        primary = plugin_files("primary", "probe")
        fallback = plugin_files("fallback", "probe")
        self.assertFalse(set(primary) & set(fallback), "one server's paths must never answer for the other's")


class FixtureTest(unittest.TestCase):
    def _write(self, directory: Path, *, fallback: bool, flag: bool, tentatives: int = 5) -> tuple[str, str, str]:
        write_fixture(
            directory,
            plugin_id="probe",
            primary_port=1111,
            fallback_port=2222 if fallback else None,
            continue_when_disabled=flag,
            max_tentatives=tentatives,
            initial_backoff_ms=200,
        )
        return (
            (directory / "settings.gradle.kts").read_text(encoding="utf-8"),
            (directory / "build.gradle.kts").read_text(encoding="utf-8"),
            (directory / "gradle.properties").read_text(encoding="utf-8"),
        )

    def test_the_fixture_names_both_repositories_and_the_flag(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            settings, build, properties = self._write(Path(directory), fallback=True, flag=True)
        self.assertIn("http://127.0.0.1:1111/primary", settings)
        self.assertIn("http://127.0.0.1:2222/fallback", settings)
        self.assertIn("allowInsecureContinueWhenDisabled.set(true)", settings)
        self.assertIn('id("com.example.probe") version "1.0" apply false', build)
        self.assertIn("systemProp.org.gradle.internal.repository.max.tentatives=5", properties)
        self.assertIn("systemProp.org.gradle.internal.repository.initial.backoff=200", properties)

    def test_a_flagged_off_fixture_says_so_and_has_no_fallback(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            settings, _, _ = self._write(Path(directory), fallback=False, flag=False)
        self.assertIn("allowInsecureContinueWhenDisabled.set(false)", settings)
        self.assertNotIn("/fallback", settings)


if __name__ == "__main__":
    unittest.main()
