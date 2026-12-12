package com.jupydroid.app.domain.model

/**
 * The probe as a POSIX sh script for the Space's shell: the consumer's own two checks - `command -v`
 * for `which`, then `<executable> --version` bounded by busybox `timeout` in the `timeout -s KILL`
 * shape `boundedShellArgs` uses (`app/src/main/java/com/jupydroid/app/data/space/BoundedSpaceShell.kt`).
 * `--version`'s stdin is closed: an executable that does not know the flag may read commands from
 * stdin instead - busybox `sh` does exactly that, and with the run's open pipe it would hold the
 * whole bound rather than answer.
 *
 * Lines starting `catalog-probe:` are the probe's own; every other line is the executable's
 * `--version` output, which [presenceFromProbe] reads for a version. `absent` is the whole answer
 * when `command -v` finds nothing; otherwise `path=` names where it was found and `version-rc=`
 * closes the run - the bare `echo` before it keeps a `--version` that forgets its trailing newline
 * from merging into the marker.
 *
 * ```
 * CHAT_HARNESS_CATALOG.first().probeScript()
 * ```
 */
fun CatalogEntry.probeScript(): String = """
  #!/bin/sh
  path=${'$'}(command -v $executable 2>/dev/null)
  if [ -z "${'$'}path" ]; then
    echo 'catalog-probe:absent'
    exit 0
  fi
  echo "catalog-probe:path=${'$'}path"
  timeout -s KILL $PROBE_VERSION_TIMEOUT_SECONDS $executable --version 2>&1 </dev/null
  rc=$?
  echo
  echo "catalog-probe:version-rc=${'$'}rc"
""".trimIndent()

/**
 * What [lines] - the output of [probeScript] run in a Space - say about this entry.
 *
 * Null when the probe did not answer: no `absent` and no `path=` marker, or a `path=` with no
 * closing `version-rc=`. The persona raises on a non-zero `--version` before it reads stdout, so a
 * version is trusted only when `version-rc=0`; for an entry with a [CatalogEntry.requiredVersion]
 * a missing or out-of-range version is [CatalogPresence.Incompatible], never "Installed". A run the
 * shell could not start at all is [CatalogPresence.NotInstalled] whatever the entry requires - see
 * [neverRanTheFile].
 *
 * ```
 * CHAT_HARNESS_CATALOG.first().presenceFromProbe(listOf("catalog-probe:absent"))   // NotInstalled
 * ```
 */
fun CatalogEntry.presenceFromProbe(lines: List<String>): CatalogPresence? {
  val marks = lines.filter { it.startsWith(PROBE_MARK_PREFIX) }
  val status = completedRun(marks)
  val absent = absentFrom(marks, status)
  return CatalogPresence.NotInstalled.takeIf { absent } ?: status?.let { verdictFor(lines, it) }
}

/** Either question's "not there": `command -v` answered for nothing, or the file never ran. */
private fun absentFrom(marks: List<String>, status: Int?): Boolean = PROBE_ABSENT in marks || status.neverRanTheFile()

/**
 * Whether `--version` never reached the executable: `126` and `127` are the shell's own statuses
 * for a failed `execve` - found but not executable, and not found, which is what a script whose
 * `#!` interpreter is gone reports.
 *
 * The path `command -v` answered for is then a file its consumer cannot use, so the entry reads as
 * absent and Install is the recovery. That is the shape an image replacement leaves of
 * `claude-agent-acp` while `node` is the image's and the adapter is in the Space's own
 * `usr/local` (ADR-0231); `CatalogProbeDeviceTest` measures both statuses through the real shell.
 */
private fun Int?.neverRanTheFile(): Boolean = this == EXIT_NOT_EXECUTABLE || this == EXIT_NOT_FOUND

/** The `--version` exit status, or null when the markers don't describe a finished run. */
private fun completedRun(marks: List<String>): Int? {
  val found = marks.any { it.startsWith(PROBE_PATH) }
  val rc = marks.firstOrNull { it.startsWith(PROBE_RC) }
    ?.removePrefix(PROBE_RC)
    ?.toIntOrNull()
  return rc.takeIf { found }
}

/** The consumer's verdict on a finished probe run: installed or incompatible, by its own rules. */
private fun CatalogEntry.verdictFor(lines: List<String>, rc: Int): CatalogPresence {
  val version = versionPrinted(lines, rc)
  val range = requiredVersion ?: return CatalogPresence.Installed(version)
  val accepted = version != null && range.contains(version)
  return CatalogPresence.Installed(version).takeIf { accepted } ?: CatalogPresence.Incompatible(version)
}

/** The first `X.Y.Z` outside the probe's own lines, or null when `--version` did not exit 0. */
private fun versionPrinted(lines: List<String>, rc: Int): CatalogVersion? {
  if (rc != VERSION_OK) return null
  return lines.filterNot { it.startsWith(PROBE_MARK_PREFIX) }.firstNotNullOfOrNull(::firstVersionIn)
}

/**
 * The first `X.Y.Z` in [line], group for group - `re.search(r"(\d+\.\d+\.\d+)")`'s leftmost match.
 * A component too large for an `Int` reads as no version rather than failing the parse.
 */
private fun firstVersionIn(line: String): CatalogVersion? {
  val parts = FIRST_SEMVER.find(line)?.groupValues?.drop(1)?.mapNotNull(String::toIntOrNull).orEmpty()
  if (parts.size != VERSION_PARTS) return null
  val (major, minor, patch) = parts
  return CatalogVersion(major, minor, patch)
}

private const val PROBE_MARK_PREFIX = "catalog-probe:"
private const val PROBE_ABSENT = "catalog-probe:absent"
private const val PROBE_PATH = "catalog-probe:path="
private const val PROBE_RC = "catalog-probe:version-rc="
private const val PROBE_VERSION_TIMEOUT_SECONDS = 15
private const val VERSION_OK = 0

/** `execve` was refused: the file was found but is not executable. */
private const val EXIT_NOT_EXECUTABLE = 126

/** `execve` failed with ENOENT - a missing file, or a script's missing `#!` interpreter. */
private const val EXIT_NOT_FOUND = 127
private const val VERSION_PARTS = 3
private val FIRST_SEMVER = Regex("(\\d+)\\.(\\d+)\\.(\\d+)")
