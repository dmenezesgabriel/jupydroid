#!/usr/bin/env python3
"""Tests for the local repository that refuses and the fixture build pointed at it.

No Gradle here: these pin what the replay hands Gradle — the 429s, the files each resolution shape
asks for, and the fixture that points a build at them. What Gradle then does with them is measured by
`check_gradle_repository_retry.py` itself, as a CI step.
"""

from __future__ import annotations

import http.client
import tempfile
import unittest
from pathlib import Path

from refusing_gradle_repository import (
    REFUSAL_STATUS,
    ResolutionShape,
    ServingRepository,
    classpath_files,
    plugin_files,
    write_fixture,
)

# A window long enough that every attempt inside one run is refused.
WINDOW_THAT_NEVER_ENDS = 3600.0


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
        with ServingRepository({"/repository/probe.pom": b"<project/>"}, 0.3) as repository:
            refused, _ = self._get(repository.port, "/repository/probe.pom")
            self.assertEqual(refused, REFUSAL_STATUS)
            self.assertEqual(len(repository.served), 1)

    def test_an_open_repository_serves_its_file(self) -> None:
        with ServingRepository({"/repository/probe.pom": b"<project/>"}, 0.0) as repository:
            status, body = self._get(repository.port, "/repository/probe.pom")
        self.assertEqual((status, body), (200, b"<project/>"))
        self.assertEqual(len(repository.arrivals), 1, "the served attempt is what shows the retry got through")

    def test_an_unknown_path_is_a_404(self) -> None:
        with ServingRepository({}, 0.0) as repository:
            status, _ = self._get(repository.port, "/repository/missing.pom")
        self.assertEqual(status, 404)

    def test_every_attempt_is_timed_even_when_it_is_refused(self) -> None:
        with ServingRepository({"/repository/probe.pom": b"<project/>"}, WINDOW_THAT_NEVER_ENDS) as repository:
            for _ in range(3):
                self._get(repository.port, "/repository/probe.pom")
        self.assertEqual(len(repository.arrivals), 3, "a refusal is the attempt that says the budget ran out")
        self.assertEqual(repository.arrivals, sorted(repository.arrivals))

    def test_a_head_is_answered_like_a_get_without_a_body(self) -> None:
        with ServingRepository({"/repository/probe.pom": b"<project/>"}, 0.0) as repository:
            connection = http.client.HTTPConnection("127.0.0.1", repository.port, timeout=5)
            try:
                connection.request("HEAD", "/repository/probe.pom")
                response = connection.getresponse()
                status, body, length = response.status, response.read(), response.getheader("Content-Length")
            finally:
                connection.close()
        self.assertEqual((status, body, length), (200, b"", str(len(b"<project/>"))))

    def test_a_head_inside_the_window_is_refused_too(self) -> None:
        with ServingRepository({"/repository/probe.pom": b"<project/>"}, WINDOW_THAT_NEVER_ENDS) as repository:
            connection = http.client.HTTPConnection("127.0.0.1", repository.port, timeout=5)
            try:
                connection.request("HEAD", "/repository/probe.pom")
                status = connection.getresponse().status
            finally:
                connection.close()
        self.assertEqual(status, REFUSAL_STATUS, "HEAD revalidates a cached POM, and it is refused like a GET")


class ProbeFilesTest(unittest.TestCase):
    def test_the_plugin_marker_is_served_under_the_plugin_id_as_its_group(self) -> None:
        files = plugin_files("probe")
        marker = (
            "/repository/com/example/probe/com.example.probe.gradle.plugin/1.0/com.example.probe.gradle.plugin-1.0.pom"
        )
        self.assertIn(marker, files, "a marker's group is the plugin id; 404 here reads as `no such plugin`")
        self.assertIn(b"<groupId>com.example.probe</groupId>", files[marker])

    def test_the_plugin_implementation_is_served_under_the_probe_group(self) -> None:
        files = plugin_files("probe")
        self.assertIn("/repository/com/example/probe/1.0/probe-1.0.pom", files)
        self.assertIn("/repository/com/example/probe/1.0/probe-1.0.jar", files)
        marker = (
            "/repository/com/example/probe/com.example.probe.gradle.plugin/1.0/com.example.probe.gradle.plugin-1.0.pom"
        )
        self.assertIn(b"<artifactId>probe</artifactId>", files[marker])

    def test_a_classpath_probe_is_served_as_the_pom_and_jar_it_asks_for(self) -> None:
        files = classpath_files("probe-classpath")
        module = "/repository/com/example/probe-classpath/1.0/probe-classpath-1.0"
        self.assertIn(f"{module}.pom", files)
        self.assertIn(f"{module}.jar", files)


class FixtureTest(unittest.TestCase):
    def _write(
        self,
        directory: Path,
        *,
        shape: ResolutionShape = ResolutionShape.PLUGIN_MARKER,
        tentatives: int = 5,
    ) -> tuple[str, str, str]:
        write_fixture(
            directory,
            probe_name="probe",
            port=1111,
            max_tentatives=tentatives,
            initial_backoff_ms=200,
            shape=shape,
        )
        return (
            (directory / "settings.gradle.kts").read_text(encoding="utf-8"),
            (directory / "build.gradle.kts").read_text(encoding="utf-8"),
            (directory / "gradle.properties").read_text(encoding="utf-8"),
        )

    def test_a_plugin_fixture_names_the_repository_and_applies_the_plugin(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            settings, build, properties = self._write(Path(directory))
        self.assertIn("http://127.0.0.1:1111/repository", settings)
        self.assertIn('id("com.example.probe") version "1.0" apply false', build)
        self.assertIn("systemProp.org.gradle.internal.repository.max.tentatives=5", properties)
        self.assertIn("systemProp.org.gradle.internal.repository.initial.backoff=200", properties)

    def test_a_classpath_fixture_asks_its_own_build_script_for_the_module(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            settings, build, _ = self._write(Path(directory), shape=ResolutionShape.BUILD_SCRIPT_CLASSPATH)
        self.assertNotIn("pluginManagement", settings, "a classpath dependency is resolved by the build script")
        self.assertIn("buildscript {", build)
        self.assertIn('classpath("com.example:probe:1.0")', build)
        self.assertIn("http://127.0.0.1:1111/repository", build)


if __name__ == "__main__":
    unittest.main()
