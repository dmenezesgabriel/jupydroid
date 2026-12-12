package com.jupydroid.app.data.space

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.jupydroid.app.data.disk.DiskSpaceRepository
import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.model.CatalogEntry
import com.jupydroid.app.domain.model.CatalogPresence
import com.jupydroid.app.domain.model.CatalogVersionRange
import com.jupydroid.app.domain.model.presenceFromProbe
import com.jupydroid.app.domain.model.probeScript
import com.jupydroid.app.domain.port.SpaceShellEvent
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.time.Duration.Companion.minutes

/**
 * **What a probe's verdict is when `command -v` found a file the Space cannot run**: the shell's own
 * statuses for a failed `execve` are measured here rather than assumed from POSIX, because the row
 * a person reads after an image replacement depends on them
 * (`app/src/main/java/com/jupydroid/app/domain/model/CatalogEntryProbe.kt`, ADR-0231).
 *
 * A file whose `#!` interpreter is gone exits 127 - the shape an image replacement leaves of
 * `claude-agent-acp`, whose adapter is in `usr/local` while `node` is the image's - and reads as
 * absent, its Install the recovery. A file that runs and complains still reads installed, and so
 * does the image's own busybox `sh`, whose `--version` exits 0 printing nothing.
 *
 * ```
 * ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
 * ANDROID_SERIAL=<serial> scripts/instrumented-suite-driver.sh \
 *   com.jupydroid.app.data.space.CatalogProbeDeviceTest
 * ```
 */
@RunWith(AndroidJUnit4::class)
class CatalogProbeDeviceTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  @Before
  fun onlyWhereASpaceCanRun() {
    assumeTrue(
      "no rootfs ships for ${Build.SUPPORTED_ABIS.first()}, so there is no Space to run",
      runCatching { SpaceAbi.of(Build.SUPPORTED_ABIS.first()) }.isSuccess,
    )
    runBlocking { baseSpaceInstaller(context).installIfNeeded() }
  }

  /** The fixtures are the Space's own files, so they leave with the test that wrote them. */
  @After
  fun removeTheFixtures() {
    FIXTURES.forEach { name -> File(baseSpaceDir(context), "$BIN_DIR/$name").delete() }
  }

  private val shell by lazy {
    spaceShell(context, DiskSpaceRepository(spacesDir(context), spaceImageInstaller(context)))
      ?: error("spaceShell is null on arm64")
  }

  /**
   * A script whose `#!` names an interpreter no image carries: `execve` fails with ENOENT, the
   * shell reports 127, and the file was never the program the probe looked for.
   */
  @Test(timeout = 300_000)
  fun aHarnessWhoseInterpreterIsGoneReadsNotInstalled() {
    val name = "jupydroid-probe-no-interpreter"
    writeFixture(name, "#!/usr/bin/env jupydroid-missing-interpreter\nexit 0\n")
    val (presence, lines) = probe(name)
    assertTrue(
      "command -v must have found the file - the row's question is about a file that is there; lines: $lines",
      lines.any { it.startsWith("catalog-probe:path=") },
    )
    assertTrue(
      "the shell must report 127 for a missing #! interpreter; lines: $lines",
      "catalog-probe:version-rc=127" in lines,
    )
    assertEquals(
      "a file whose interpreter is gone must read as absent; the probe said $presence. Lines: $lines",
      CatalogPresence.NotInstalled,
      presence,
    )
  }

  /**
   * A script that runs and exits 3 answered the probe in the ordinary way - found, no version - so
   * a non-zero `--version` alone is not what makes an entry absent.
   */
  @Test(timeout = 300_000)
  fun aFileThatRunsAndComplainsStillReadsInstalled() {
    val name = "jupydroid-probe-exits-three"
    writeFixture(name, "#!/bin/sh\nexit 3\n")
    val (presence, lines) = probe(name)
    assertTrue(
      "the shell must report the script's own exit status, 3; lines: $lines",
      "catalog-probe:version-rc=3" in lines,
    )
    assertEquals(
      "a file that ran must read installed; the probe said $presence. Lines: $lines",
      CatalogPresence.Installed(null),
      presence,
    )
  }

  /**
   * The image's own shell, measured rather than assumed: busybox `sh --version` exits 0 printing
   * nothing, which is why the `Shells` section's `sh` row keeps reading installed.
   */
  @Test(timeout = 300_000)
  fun theImagesOwnShellReadsInstalled() {
    val (presence, lines) = probe("sh")
    assertTrue(
      "busybox sh --version must exit 0; lines: $lines",
      "catalog-probe:version-rc=0" in lines,
    )
    assertEquals(
      "the image's sh must read installed; the probe said $presence. Lines: $lines",
      CatalogPresence.Installed(null),
      presence,
    )
  }

  /** [executable]'s probe run through the real shell, with its presence-only verdict. */
  private fun probe(executable: String): Pair<CatalogPresence?, List<String>> {
    val entry = FixtureEntry(executable)
    val script = entry.probeScript()
    val probeRun = shell.run(BASE_SPACE.id, script, PROBE_BOUND)
    val events = runBlocking { probeRun.toList() }
    val outputs = events.filterIsInstance<SpaceShellEvent.Output>()
    val lines = outputs.map { it.line }
    assertTrue(
      "probe of '$executable' did not finish; expected one Finished, got $events",
      events.lastOrNull() is SpaceShellEvent.Finished,
    )
    val presence = entry.presenceFromProbe(lines)
    return presence to lines
  }

  private fun writeFixture(name: String, script: String) {
    val binDir = File(baseSpaceDir(context), BIN_DIR)
    binDir.mkdirs()
    val file = File(binDir, name)
    file.writeText(script)
    check(file.setExecutable(true)) { "could not make $file executable; expected setExecutable(true) to hold" }
  }

  /** A catalog entry with no requirement of its own - the presence-only question the probe answers. */
  private class FixtureEntry(override val executable: String) : CatalogEntry {
    override val id: String = executable
    override val name: String = executable
    override val requiredVersion: CatalogVersionRange? = null
    override val consumerName: String = "the Chat"
    override val whatItAdds: String = ""
    override val installable: Boolean = false
  }

  private companion object {
    /** On the Space's PATH (`app/src/main/java/com/jupydroid/app/data/space/SpaceRuntime.kt`). */
    const val BIN_DIR = "usr/local/bin"

    val FIXTURES = listOf("jupydroid-probe-no-interpreter", "jupydroid-probe-exits-three")

    val PROBE_BOUND = 1.minutes
  }
}
