#!/usr/bin/env python3
"""A local Gradle repository that refuses requests, and the throw-away build pointed at it.

Gradle retries a repository it cannot reach `org.gradle.internal.repository.max.tentatives` times and
then disables it; a disabled repository either ends the build or is skipped, depending on the
repository's `allowInsecureContinueWhenDisabled`. Reproducing that needs two things this module
provides: a Maven repository that answers `429` until a window ends, and a build whose only job is to
resolve one plugin marker from two such repositories.

It knows nothing about policies, scenarios or verdicts — `check_gradle_repository_failover.py`
measures what a build does with it.
"""

from __future__ import annotations

import http.server
import io
import threading
import time
import zipfile
from pathlib import Path

REFUSAL_STATUS = 429
PLUGIN_VERSION = "1.0"
PROBE_GROUP = "com.example"

# A refusing repository holds the request long enough for a rebuild to see the same failure, and an
# open one serves its files on the first request.
WINDOW_THAT_NEVER_ENDS = 3600.0


class ServingRepository:
    """A local Maven repository that answers 429 until its refusal window ends, then serves its files."""

    def __init__(self, files: dict[str, bytes], refusal_window_seconds: float) -> None:
        self._files = files
        self._window_seconds = refusal_window_seconds
        self._refusing_since: float | None = None
        self.served: list[str] = []
        self._server = http.server.ThreadingHTTPServer(("127.0.0.1", 0), self._handler())
        self.port: int = self._server.server_address[1]

    def _handler(self) -> type[http.server.BaseHTTPRequestHandler]:
        owner = self

        class Handler(http.server.BaseHTTPRequestHandler):
            def do_GET(self) -> None:
                owner._respond(self)

            def log_message(self, format: str, *args: object) -> None:
                return

        return Handler

    def _refusing(self) -> bool:
        now = time.monotonic()
        if self._refusing_since is None:
            self._refusing_since = now
        return now - self._refusing_since < self._window_seconds

    def _respond(self, handler: http.server.BaseHTTPRequestHandler) -> None:
        self.served.append(handler.path)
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
        handler.wfile.write(body)

    def __enter__(self) -> ServingRepository:
        threading.Thread(target=self._server.serve_forever, daemon=True).start()
        return self

    def __exit__(self, *_: object) -> None:
        self._server.shutdown()
        self._server.server_close()


def plugin_files(mount: str, plugin_id: str) -> dict[str, bytes]:
    """The marker, its implementation POM and an empty jar, at the paths Gradle requests them."""
    group_path = PROBE_GROUP.replace(".", "/")
    marker_artifact = f"{PROBE_GROUP}.{plugin_id}.gradle.plugin"
    marker = f"/{mount}/{group_path}/{marker_artifact}/{PLUGIN_VERSION}/{marker_artifact}-{PLUGIN_VERSION}.pom"
    implementation = f"/{mount}/{group_path}/{plugin_id}/{PLUGIN_VERSION}"
    return {
        marker: _marker_pom(plugin_id),
        f"{implementation}/{plugin_id}-{PLUGIN_VERSION}.pom": _implementation_pom(plugin_id),
        f"{implementation}/{plugin_id}-{PLUGIN_VERSION}.jar": _empty_jar(),
    }


def _marker_pom(plugin_id: str) -> bytes:
    return f"""<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>
  <groupId>{PROBE_GROUP}</groupId>
  <artifactId>{PROBE_GROUP}.{plugin_id}.gradle.plugin</artifactId>
  <version>{PLUGIN_VERSION}</version>
  <packaging>pom</packaging>
  <dependencies>
    <dependency>
      <groupId>{PROBE_GROUP}</groupId>
      <artifactId>{plugin_id}</artifactId>
      <version>{PLUGIN_VERSION}</version>
    </dependency>
  </dependencies>
</project>
""".encode()


def _implementation_pom(plugin_id: str) -> bytes:
    return f"""<?xml version="1.0" encoding="UTF-8"?>
<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>
  <groupId>{PROBE_GROUP}</groupId>
  <artifactId>{plugin_id}</artifactId>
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
    plugin_id: str,
    primary_port: int,
    fallback_port: int | None,
    continue_when_disabled: bool,
    max_tentatives: int,
    initial_backoff_ms: int,
) -> None:
    """A throw-away build whose only job is to resolve one plugin from the two local repositories."""
    directory.mkdir(parents=True, exist_ok=True)
    (directory / "settings.gradle.kts").write_text(
        _settings_text(plugin_id, primary_port, fallback_port, continue_when_disabled), encoding="utf-8"
    )
    (directory / "build.gradle.kts").write_text(_build_text(plugin_id), encoding="utf-8")
    (directory / "gradle.properties").write_text(_properties_text(max_tentatives, initial_backoff_ms), encoding="utf-8")


def _settings_text(plugin_id: str, primary_port: int, fallback_port: int | None, continue_when_disabled: bool) -> str:
    repositories = [_repository_text("primary", primary_port, continue_when_disabled)]
    if fallback_port is not None:
        repositories.append(_repository_text("fallback", fallback_port, None))
    joined = "\n".join(repositories)
    return f"""pluginManagement {{
    repositories {{
{joined}
    }}
}}

rootProject.name = "repository-failover-probe-{plugin_id}"
"""


def _repository_text(mount: str, port: int, continue_when_disabled: bool | None) -> str:
    lines = [
        f'        maven("http://127.0.0.1:{port}/{mount}") {{',
        "            isAllowInsecureProtocol = true",
    ]
    if continue_when_disabled is not None:
        flag = str(continue_when_disabled).lower()
        lines.append(f"            allowInsecureContinueWhenDisabled.set({flag})")
    lines.append("        }")
    return "\n".join(lines)


def _build_text(plugin_id: str) -> str:
    return f"""plugins {{
    id("{PROBE_GROUP}.{plugin_id}") version "{PLUGIN_VERSION}" apply false
}}
"""


def _properties_text(max_tentatives: int, initial_backoff_ms: int) -> str:
    return (
        f"systemProp.org.gradle.internal.repository.max.tentatives={max_tentatives}\n"
        f"systemProp.org.gradle.internal.repository.initial.backoff={initial_backoff_ms}\n"
        "org.gradle.configuration-cache=false\n"
        "org.gradle.caching=false\n"
    )
