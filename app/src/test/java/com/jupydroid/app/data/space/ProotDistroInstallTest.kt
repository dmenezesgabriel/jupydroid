package com.jupydroid.app.data.space

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * proot-distro's delivery: pip's own verdict (`pkgs/lib/<python>/site-packages/proot_distro`)
 * decides whether the pinned install runs, and a failure is logged, never thrown - an
 * offline first start must not lock a person out of the Space, and the `docker` front
 * retries the same command where it would matter.
 */
class ProotDistroInstallTest {
  @get:Rule
  val tempFolder = TemporaryFolder()

  @Test
  fun ensureInstalled_doesNothingWherePipAlreadyLandedThePackage() = runTest {
    val spaceDir = tempFolder.newFolder("space-1")
    File(spaceDir, "pkgs/lib/python3.12/site-packages/proot_distro").mkdirs()
    val ran = mutableListOf<String>()

    ProotDistroInstall.ensureInstalled(
      spaceDir,
      run = {
        ran += it
        ProcessOutcome(0, "")
      },
    )

    assertTrue(ran.isEmpty())
  }

  /** The version dir is the interpreter's, not ours to pin: `python3.9` counts the same. */
  @Test
  fun ensureInstalled_seesThePackageUnderAnyInterpreterVersion() = runTest {
    val spaceDir = tempFolder.newFolder("space-1")
    File(spaceDir, "pkgs/lib/python3.9/site-packages/proot_distro").mkdirs()
    val ran = mutableListOf<String>()

    ProotDistroInstall.ensureInstalled(
      spaceDir,
      run = {
        ran += it
        ProcessOutcome(0, "")
      },
    )

    assertTrue(ran.isEmpty())
  }

  @Test
  fun ensureInstalled_runsThePinnedInstallWhenThePackageIsAbsent() = runTest {
    val spaceDir = tempFolder.newFolder("space-1")
    val ran = mutableListOf<String>()

    ProotDistroInstall.ensureInstalled(
      spaceDir,
      run = {
        ran += it
        ProcessOutcome(0, "")
      },
    )

    assertEquals(listOf("python3 -m pip install --no-input 'proot-distro==5.10.3'"), ran)
  }

  @Test
  fun ensureInstalled_logsAndMovesOnWhenTheInstallFails() = runTest {
    val spaceDir = tempFolder.newFolder("space-1")
    val log = RecordingSpaceLifecycleLog()

    ProotDistroInstall.ensureInstalled(
      spaceDir,
      run = { ProcessOutcome(1, "Temporary failure in name resolution") },
      log = log,
    )

    val (stage, fields) = log.sightings.single()
    assertEquals("proot-distro install failed", stage)
    assertEquals("1", fields["exitCode"])
    assertEquals("Temporary failure in name resolution", fields["output"])
  }

  private class RecordingSpaceLifecycleLog : SpaceLifecycleLog {
    val sightings = mutableListOf<Pair<String, Map<String, String>>>()

    override fun reached(stage: String, fields: Map<String, String>) {
      sightings += stage to fields
    }

    override fun failed(stage: String, cause: Throwable) = Unit
  }
}
