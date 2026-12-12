package com.jupydroid.app.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogEntryProbeTest {
  private val opencode = CHAT_HARNESS_CATALOG.first { it.id == "opencode" }
  private val claude = CHAT_HARNESS_CATALOG.first { it.id == "claude-agent-acp" }
  private val zsh = TERMINAL_SHELL_CATALOG.first { it.id == "zsh" }

  /**
   * The script asks the persona's own two questions in the Space's shell: `command -v` for the
   * `which` check, then `<executable> --version` bounded - `_check_opencode`'s
   * `usr/lib/python3.12/site-packages/jupyter_ai_acp_client/acp_personas/opencode.py` in the
   * shipped rootfs.
   */
  @Test
  fun probeScript_asksWhichThenVersionForTheHarnesssExecutable() {
    val script = opencode.probeScript()
    assertTrue(script.contains("command -v opencode"))
    assertTrue(script.contains("opencode --version"))
    assertTrue(script.contains("timeout"))
    val claudeScript = claude.probeScript()
    assertTrue(claudeScript.contains("command -v claude-agent-acp"))
    assertTrue(claudeScript.contains("claude-agent-acp --version"))
  }

  /** The whole script, byte for byte: the markers are the contract [presenceFromProbe] reads back. */
  @Test
  fun probeScript_isTheScriptByteForByte() {
    assertEquals(
      """
      #!/bin/sh
      path=${'$'}(command -v opencode 2>/dev/null)
      if [ -z "${'$'}path" ]; then
        echo 'catalog-probe:absent'
        exit 0
      fi
      echo "catalog-probe:path=${'$'}path"
      timeout -s KILL 15 opencode --version 2>&1 </dev/null
      rc=$?
      echo
      echo "catalog-probe:version-rc=${'$'}rc"
      """.trimIndent(),
      opencode.probeScript(),
    )
  }

  /** `command -v` finding nothing is the whole answer: the persona's `which` check fails. */
  @Test
  fun presenceFromProbe_findsNoExecutable_isNotInstalled() {
    assertEquals(CatalogPresence.NotInstalled, opencode.presenceFromProbe(listOf("catalog-probe:absent")))
  }

  /**
   * No `catalog-probe:` markers at all, or a `path=` with no closing `version-rc=`, means the
   * probe never answered - which is not the same as answering "not installed".
   */
  @Test
  fun presenceFromProbe_probeDidNotAnswer_isNull() {
    assertNull(opencode.presenceFromProbe(emptyList()))
    assertNull(opencode.presenceFromProbe(listOf("noise", "more noise")))
    assertNull(
      opencode.presenceFromProbe(
        listOf("catalog-probe:path=/usr/local/bin/opencode", "1.19.3"),
      ),
    )
  }

  /** The executable answered `--version` cleanly: installed, with the version it printed. */
  @Test
  fun presenceFromProbe_versionAnswered_isInstalledWithIt() {
    val presence = opencode.presenceFromProbe(
      listOf(
        "catalog-probe:path=/usr/local/bin/opencode",
        "1.19.3",
        "",
        "catalog-probe:version-rc=0",
      ),
    )
    assertEquals(CatalogPresence.Installed(CatalogVersion(1, 19, 3)), presence)
  }

  /**
   * The persona's `re.search(r"(\d+\.\d+\.\d+)")` takes the leftmost match, so the first
   * `X.Y.Z` in the output is the version - here `2.0.0`, not the build stamp's `2024.11.21`.
   */
  @Test
  fun presenceFromProbe_takesTheLeftmostSemver() {
    val presence = opencode.presenceFromProbe(
      listOf(
        "catalog-probe:path=/usr/local/bin/opencode",
        "opencode 2.0.0 build 2024.11.21.5",
        "catalog-probe:version-rc=0",
      ),
    )
    assertEquals(CatalogPresence.Incompatible(CatalogVersion(2, 0, 0)), presence)
  }

  /** The `path=` line is the probe's own, not version output: digits in it are never read. */
  @Test
  fun presenceFromProbe_digitsInThePathLineAreNotTheVersion() {
    val presence = claude.presenceFromProbe(
      listOf(
        "catalog-probe:path=/opt/1.2.3/bin/claude-agent-acp",
        "0.97.0",
        "catalog-probe:version-rc=0",
      ),
    )
    assertEquals(CatalogPresence.Installed(CatalogVersion(0, 97, 0)), presence)
  }

  /** The persona raises on a non-zero `--version` before it ever reads stdout, so neither do we. */
  @Test
  fun presenceFromProbe_failedVersionRun_isNotTrusted() {
    val presence = opencode.presenceFromProbe(
      listOf(
        "catalog-probe:path=/usr/local/bin/opencode",
        "1.19.3",
        "catalog-probe:version-rc=1",
      ),
    )
    assertEquals(CatalogPresence.Incompatible(null), presence)
  }

  /** Inside `>=1.0.0,<2` the persona lists the harness; its own floor and a mid-range build hold. */
  @Test
  fun presenceFromProbe_opencodeInsideItsRange_isInstalled() {
    assertEquals(
      CatalogPresence.Installed(CatalogVersion(1, 0, 0)),
      opencode.presenceFromProbe(installedOutput("1.0.0")),
    )
    assertEquals(
      CatalogPresence.Installed(CatalogVersion(1, 19, 3)),
      opencode.presenceFromProbe(installedOutput("opencode 1.19.3")),
    )
  }

  /** Below the floor or at the ceiling the persona refuses at import, so it is not "Installed". */
  @Test
  fun presenceFromProbe_opencodeOutsideItsRange_isIncompatible() {
    assertEquals(
      CatalogPresence.Incompatible(CatalogVersion(0, 9, 9)),
      opencode.presenceFromProbe(installedOutput("0.9.9")),
    )
    assertEquals(
      CatalogPresence.Incompatible(CatalogVersion(2, 0, 0)),
      opencode.presenceFromProbe(installedOutput("2.0.0")),
    )
    assertEquals(
      CatalogPresence.Incompatible(CatalogVersion(2, 0, 1)),
      opencode.presenceFromProbe(installedOutput("2.0.1")),
    )
  }

  /** Found but no readable version is still a refusal for a persona that requires one. */
  @Test
  fun presenceFromProbe_opencodeWithNoReadableVersion_isIncompatible() {
    assertEquals(CatalogPresence.Incompatible(null), opencode.presenceFromProbe(installedOutput("no version here")))
    assertEquals(CatalogPresence.Incompatible(null), opencode.presenceFromProbe(installedOutput("1.19.3", rc = 1)))
  }

  /** A version component too large for an Int is no version at all, not a crash in the parse. */
  @Test
  fun presenceFromProbe_versionComponentOverflowingInt_isNoVersion() {
    assertEquals(
      CatalogPresence.Incompatible(null),
      opencode.presenceFromProbe(installedOutput("99999999999.0.0.0")),
    )
  }

  /**
   * claude's persona checks `shutil.which` alone, so an answer - a version, none, even a
   * `--version` that ran and complained - leaves it installed; the version is what was found,
   * never a requirement. Only a run that never reached the file reads as absent
   * (`presenceFromProbe_harnessWhoseInterpreterIsGone_isNotInstalled`).
   */
  @Test
  fun presenceFromProbe_claudeIsPresenceOnly() {
    val installed = claude.presenceFromProbe(
      listOf("catalog-probe:path=/usr/bin/claude-agent-acp", "0.97.0", "catalog-probe:version-rc=0"),
    )
    assertEquals(CatalogPresence.Installed(CatalogVersion(0, 97, 0)), installed)
    val noVersion = claude.presenceFromProbe(
      listOf("catalog-probe:path=/usr/bin/claude-agent-acp", "not a version", "catalog-probe:version-rc=1"),
    )
    assertEquals(CatalogPresence.Installed(null), noVersion)
  }

  /**
   * The file `command -v` answered for cannot run at all - what an image replacement leaves of
   * claude until apk puts `nodejs` back, because the adapter is in `usr/local` while its
   * interpreter is the image's. The shell reports that with its own status for a failed `execve`
   * (127, "can't execute"), the run never reached the harness, and the row must read as absent so
   * its Install is the recovery (ADR-0231, `CatalogProbeDeviceTest`).
   */
  @Test
  fun presenceFromProbe_harnessWhoseInterpreterIsGone_isNotInstalled() {
    val claudeRun = probeRunOf("claude-agent-acp", "env: can't execute 'node': No such file or directory", 127)
    assertEquals(CatalogPresence.NotInstalled, claude.presenceFromProbe(claudeRun))
    val opencodeRun = probeRunOf("opencode", "sh: /usr/local/bin/opencode: not found", 127)
    assertEquals(CatalogPresence.NotInstalled, opencode.presenceFromProbe(opencodeRun))
  }

  /** The shell's other status for "this file never ran": it was found but could not be executed. */
  @Test
  fun presenceFromProbe_aFileTheShellCouldNotRun_isNotInstalled() {
    val run = probeRunOf("claude-agent-acp", "sh: /usr/local/bin/claude-agent-acp: permission denied", 126)
    assertEquals(CatalogPresence.NotInstalled, claude.presenceFromProbe(run))
  }

  /**
   * A run that happened and answered nothing is still a run: the image's own busybox `sh --version`
   * exits 0 with no output (measured, `CatalogProbeDeviceTest`), and the shipped shell must not
   * read as missing because its `--version` prints no version.
   */
  @Test
  fun presenceFromProbe_aShellWhoseVersionRunPrintedNothing_isInstalled() {
    val sh = TERMINAL_SHELL_CATALOG.first { it.id == "sh" }
    assertEquals(
      CatalogPresence.Installed(null),
      sh.presenceFromProbe(listOf("catalog-probe:path=/bin/sh", "", "catalog-probe:version-rc=0")),
    )
  }

  /** The verdict reads the harness's own range, not a hardcoded one: a `>=2,<3` harness refuses 1.x. */
  @Test
  fun presenceFromProbe_usesTheHarnesssOwnRange() {
    val future = ChatHarness(
      id = "future",
      name = "Future",
      executable = "future",
      requiredVersion = CatalogVersionRange(CatalogVersion(2, 0, 0), CatalogVersion(3, 0, 0)),
      whatItAdds = "",
    )
    val accepted = future.presenceFromProbe(
      listOf("catalog-probe:path=/usr/local/bin/future", "2.5.0", "catalog-probe:version-rc=0"),
    )
    assertEquals(CatalogPresence.Installed(CatalogVersion(2, 5, 0)), accepted)
    val refused = future.presenceFromProbe(
      listOf("catalog-probe:path=/usr/local/bin/future", "1.19.3", "catalog-probe:version-rc=0"),
    )
    assertEquals(CatalogPresence.Incompatible(CatalogVersion(1, 19, 3)), refused)
  }

  /** The same script serves a shell: `command -v` and a bounded `--version` on its executable. */
  @Test
  fun probeScript_asksWhichThenVersionForAShellsExecutable() {
    val script = zsh.probeScript()
    assertTrue(script.contains("command -v zsh"))
    assertTrue(script.contains("zsh --version"))
    assertTrue(script.contains("timeout"))
  }

  /**
   * A shell is presence-only like claude's `which` check: `zsh --version` prints `zsh 5.9` - no
   * `X.Y.Z` - so the answer is Installed with no version, and a failed `--version` cannot make an
   * installed shell read Incompatible.
   */
  @Test
  fun presenceFromProbe_aShellIsPresenceOnly() {
    val installed = zsh.presenceFromProbe(
      listOf("catalog-probe:path=/bin/zsh", "zsh 5.9 (aarch64-alpine-linux-musl)", "catalog-probe:version-rc=0"),
    )
    assertEquals(CatalogPresence.Installed(null), installed)
    val failedVersion = zsh.presenceFromProbe(
      listOf("catalog-probe:path=/bin/zsh", "zsh: bad option", "catalog-probe:version-rc=1"),
    )
    assertEquals(CatalogPresence.Installed(null), failedVersion)
  }

  /** `command -v` finding no `zsh` is the whole answer: the next terminal starts `sh`. */
  @Test
  fun presenceFromProbe_noShellOnThePath_isNotInstalled() {
    assertEquals(CatalogPresence.NotInstalled, zsh.presenceFromProbe(listOf("catalog-probe:absent")))
  }

  /** The shape `probeScript` writes when the executable answers: path, its `--version` text, rc. */
  private fun installedOutput(versionText: String, rc: Int = 0): List<String> = listOf(
    "catalog-probe:path=/usr/local/bin/opencode",
    versionText,
    "",
    "catalog-probe:version-rc=$rc",
  )

  /** The same shape for [executable], with the message and status a failed run printed. */
  private fun probeRunOf(executable: String, message: String, rc: Int): List<String> = listOf(
    "catalog-probe:path=/usr/local/bin/$executable",
    message,
    "catalog-probe:version-rc=$rc",
  )
}
