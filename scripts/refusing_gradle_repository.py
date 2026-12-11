#!/usr/bin/env python3
"""A local Gradle repository that refuses requests, and the throw-away build pointed at it.

Gradle retries a repository that answers `429` (and `408`, and a 5xx)
`org.gradle.internal.repository.max.tentatives` times, sleeping
`org.gradle.internal.repository.initial.backoff` ms and doubling, and then disables it for the rest of
the build and fails the resolve. Reproducing that needs two things this module provides: a Maven
repository that answers `429` until a window ends, and a build whose only job is to resolve one probe
from it.

It knows nothing about policies, scenarios or verdicts — `check_gradle_repository_retry.py` measures
what a build does with it.
"""

from __future__ import annotations

import http.server
import io
import threading
import time
import zipfile
from enum import StrEnum
from pathlib import Path

REFUSAL_STATUS = 429
PLUGIN_VERSION = "1.0"
PROBE_GROUP = "com.example"
REPOSITORY_MOUNT = "repository"


class ResolutionShape(StrEnum):
    """Which Gradle path asks the refusing repository for the probe.

    `PLUGIN_MARKER` is plugin resolution, the path that failed a CI run as `Plugin [id: …] was not
    found`; `BUILD_SCRIPT_CLASSPATH` is build-script dependency resolution, the path that failed
    another as `Could not GET … Received status code 429`. One retry budget sits under both, so both
    shapes are replayed rather than one standing in for the other.
    """

    PLUGIN_MARKER = "plugin-marker"
    BUILD_SCRIPT_CLASSPATH = "build-script-classpath"


class ServingRepository:
    """A local Maven repository that answers 429 until its refusal window ends, then serves its files."""

    def __init__(self, files: dict[str, bytes], refusal_window_seconds: float) -> None:
        self._files = files
        self._window_seconds = refusal_window_seconds
        self._refusing_since: float | None = None
        self.served: list[str] = []
        # Every attempt's arrival, refused ones included: the count is what separates `Gradle retried
        # the budget` from `Gradle stopped after one`, which the build's own message cannot tell.
        self.arrivals: list[float] = []
        self._server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), self._handler())
        self.port: int = self._server.server_address[1]

    def _handler(self) -> type[http.server.BaseHTTPRequestHandler]:
        owner = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def do_GET(self) -> None:
                owner._respond(self)

            def do_HEAD(self) -> None:
                owner._respond(self, with_body=False)

            def log_message(self, format: str, *args: object) -> None:
                return

        return Handler

    def _refusing(self) -> bool:
        now = time.monotonic()
        if self._refusing_since is None:
            self._refusing_since = now
        return now - self._refusing_since < self._window_seconds

    def _respond(self, handler: http.server.BaseHTTPRequestHandler, *, with_body: bool = True) -> None:
        self.served.append(handler.path)
        self.arrivals.append(time.monotonic())
        if self._refusing():
            handler.send_response(REFUSAL_STATUS)
            handler.send_header("Retry-After", "0")
            handler.end_headers()
            return
        body = self._files.get(handler.path)
        if body is None:
            handler.send_response(404)
            handler.end_headers()
            return
        handler.send_response(200)
        handler.send_header("Content-Length", str(len(body)))
        handler.end_headers()
        if with_body:
            handler.wfile.write(body)

    def __enter__(self) -> ServingRepository:
        threading.Thread(target=self._server.serve_forever, daemon=True).start()
        return self

    def __exit__(self, *_: object) -> None:
        self._server.shutdown()
        self._server.server_close()


def plugin_files(probe_name: str) -> dict[str, bytes]:
    """The marker, its implementation POM and an empty jar, at the paths Gradle requests them.

    A plugin marker's Maven group is the plugin id itself: the marker for plugin `com.example.probe`
    lives at `com/example/probe/com.example.probe.gradle.plugin/…` and its implementation at
    `com/example/probe/…`. Gradle reads a 404 on the marker as "no such plugin", so a fixture that put
    the marker under the implementation's group made the plugin scenario unwinnable.
    """
    plugin_id = f"{PROBE_GROUP}.{probe_name}"
    marker_artifact = f"{plugin_id}.gradle.plugin"
    marker = f"/{REPOSITORY_MOUNT}/{plugin_id.replace('.', '/')}/{marker_artifact}/{PLUGIN_VERSION}"
    implementation = f"/{REPOSITORY_MOUNT}/{PROBE_GROUP.replace('.', '/')}/{probe_name}/{PLUGIN_VERSION}"
    return {
        f"{marker}/{marker_artifact}-{PLUGIN_VERSION}.pom": _marker_pom(probe_name),
        f"{implementation}/{probe_name}-{PLUGIN_VERSION}.pom": _implementation_pom(probe_name),
        f"{implementation}/{probe_name}-{PLUGIN_VERSION}.jar": _empty_jar(),
    }


def classpath_files(module_name: str) -> dict[str, bytes]:
    """The POM and empty jar that a build script's `classpath(...)` dependency resolves."""
    group_path = PROBE_GROUP.replace(".", "/")
    module = f"/{REPOSITORY_MOUNT}/{group_path}/{module_name}/{PLUGIN_VERSION}/{module_name}-{PLUGIN_VERSION}"
    return {f"{module}.pom": _implementation_pom(module_name), f"{module}.jar": _empty_jar()}


def _marker_pom(probe_name: str) -> bytes:
    plugin_id = f"{PROBE_GROUP}.{probe_name}"
    return f"""<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>
  <groupId>{plugin_id}</groupId>
  <artifactId>{plugin_id}.gradle.plugin</artifactId>
  <version>{PLUGIN_VERSION}</version>
  <packaging>pom</packaging>
  <dependencies>
    <dependency>
      <groupId>{PROBE_GROUP}</groupId>
      <artifactId>{probe_name}</artifactId>
      <version>{PLUGIN_VERSION}</version>
    </dependency>
  </dependencies>
</project>
""".encode()


def _implementation_pom(artifact_id: str) -> bytes:
    return f"""<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>
  <groupId>{PROBE_GROUP}</groupId>
  <artifactId>{artifact_id}</artifactId>
  <version>{PLUGIN_VERSION}</version>
  <packaging>jar</packaging>
</project>
""".encode()


def _empty_jar() -> bytes:
    buffer = io.BytesIO()
    with zipfile.ZipFile(buffer, "w") as archive:
        archive.writestr("META-INF/MANIFEST.MF", "Manifest-Version: 1.0\n")
    return buffer.getvalue()


def write_fixture(
    directory: Path,
    *,
    probe_name: str,
    port: int,
    max_tentatives: int,
    initial_backoff_ms: int,
    shape: ResolutionShape = ResolutionShape.PLUGIN_MARKER,
) -> None:
    """A throw-away build whose only job is to resolve one probe from the local repository."""
    directory.mkdir(parents=True, exist_ok=True)
    (directory / "settings.gradle.kts").write_text(_settings_text(probe_name, port, shape), encoding="utf-8")
    (directory / "build.gradle.kts").write_text(_build_text(probe_name, port, shape), encoding="utf-8")
    (directory / "gradle.properties").write_text(_properties_text(max_tentatives, initial_backoff_ms), encoding="utf-8")


def _settings_text(probe_name: str, port: int, shape: ResolutionShape) -> str:
    header = ""
    if shape is ResolutionShape.PLUGIN_MARKER:
        header = f"pluginManagement {{\n    repositories {{\n{_repository_text(port)}\n    }}\n}}\n\n"
    return f'{header}rootProject.name = "repository-retry-probe-{probe_name}"\n'


def _repository_text(port: int) -> str:
    return "\n".join(
        [
            f'        maven("http://127.0.0.1:{port}/{REPOSITORY_MOUNT}") {{',
            "            isAllowInsecureProtocol = true",
            "        }",
        ]
    )


def _build_text(probe_name: str, port: int, shape: ResolutionShape) -> str:
    if shape is ResolutionShape.BUILD_SCRIPT_CLASSPATH:
        return f"""buildscript {{
    repositories {{
{_repository_text(port)}
    }}
    dependencies {{
        classpath("{PROBE_GROUP}:{probe_name}:{PLUGIN_VERSION}")
    }}
}}
"""
    return f"""plugins {{
    id("{PROBE_GROUP}.{probe_name}") version "{PLUGIN_VERSION}" apply false
}}
"""


def _properties_text(max_tentatives: int, initial_backoff_ms: int) -> str:
    return (
        f"systemProp.org.gradle.internal.repository.max.tentatives={max_tentatives}\n"
        f"systemProp.org.gradle.internal.repository.initial.backoff={initial_backoff_ms}\n"
        "org.gradle.configuration-cache=false\n"
        "org.gradle.caching=false\n"
    )
