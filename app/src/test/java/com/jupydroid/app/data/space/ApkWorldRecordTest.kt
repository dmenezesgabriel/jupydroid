package com.jupydroid.app.data.space

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/**
 * The record an image replacement leaves: what the Space's own `etc/apk/world` named that the new
 * image's world does not. It is taken before the delete, so an extract that dies half way still
 * leaves the user's packages for the retried start (ADR-0231).
 */
class ApkWorldRecordTest {
  @get:Rule val tempFolder = TemporaryFolder()

  private val record = ApkWorldRecord()

  @Test
  fun aroundImageReplace_recordsThePackagesTheNewImageDoesNotCarry() = runTest {
    val spaceDir = spaceWithWorld("busybox\ngit\ntree\n")

    record.aroundImageReplace(spaceDir) { writeWorld(spaceDir, "busybox\ngit\n") }

    assertEquals(setOf("tree"), pendingNames(spaceDir))
  }

  @Test
  fun aroundImageReplace_recordsNothingWhenTheNewImageCarriesEverything() = runTest {
    val spaceDir = spaceWithWorld("busybox\ngit\n")

    record.aroundImageReplace(spaceDir) { writeWorld(spaceDir, "busybox\ngit\n") }

    assertTrue(pendingNames(spaceDir).isEmpty())
  }

  @Test
  fun aroundImageReplace_recordsNothingWhenTheSpaceHasNoWorld() = runTest {
    val spaceDir = tempFolder.newFolder("base")

    record.aroundImageReplace(spaceDir) { writeWorld(spaceDir, "busybox\n") }

    assertTrue(pendingNames(spaceDir).isEmpty())
  }

  /** A bump that arrives before the previous record was restored must not drop it. */
  @Test
  fun aroundImageReplace_keepsWhatAnEarlierReplaceLeftPending() = runTest {
    val spaceDir = spaceWithWorld("busybox\ntree\n")
    record.aroundImageReplace(spaceDir) { writeWorld(spaceDir, "busybox\n") }
    appendUserPackage(spaceDir, "wget")

    record.aroundImageReplace(spaceDir) { writeWorld(spaceDir, "busybox\n") }

    assertEquals(setOf("tree", "wget"), pendingNames(spaceDir))
  }

  @Test
  fun aroundImageReplace_recordsTheOldWorldWhenTheExtractFails() = runTest {
    val spaceDir = spaceWithWorld("busybox\ntree\n")

    val failed = replaceDoesNotFinish(spaceDir)

    assertTrue(failed)
    assertEquals(setOf("busybox", "tree"), pendingNames(spaceDir))
  }

  @Test
  fun aroundImageReplace_derivesTheDeltaAfterAFailedExtractRanAgain() = runTest {
    val spaceDir = spaceWithWorld("busybox\ntree\n")
    replaceDoesNotFinish(spaceDir)

    record.aroundImageReplace(spaceDir) { writeWorld(spaceDir, "busybox\n") }

    assertEquals(setOf("tree"), pendingNames(spaceDir))
  }

  @Test
  fun remove_dropsOnlyThePackageApkAdded() = runTest {
    val spaceDir = spaceWithWorld("busybox\ntree\nwget\n")
    record.aroundImageReplace(spaceDir) { writeWorld(spaceDir, "busybox\n") }

    record.remove(spaceDir, "tree")

    assertEquals(setOf("wget"), pendingNames(spaceDir))
  }

  @Test
  fun remove_deletesTheRecordWhenItNamesTheLastPackage() = runTest {
    val spaceDir = spaceWithWorld("busybox\ntree\n")
    record.aroundImageReplace(spaceDir) { writeWorld(spaceDir, "busybox\n") }

    record.remove(spaceDir, "tree")

    assertTrue(pendingNames(spaceDir).isEmpty())
  }

  private suspend fun pendingNames(spaceDir: File): Set<String> {
    val pending = record.pending(spaceDir)
    return pending.names
  }

  /** An extract that dies after the record is taken; the test only needs it not to complete. */
  private suspend fun replaceDoesNotFinish(spaceDir: File): Boolean =
    runCatching { record.aroundImageReplace(spaceDir) { throw IOException("no space left") } }.isFailure

  private fun spaceWithWorld(world: String): File {
    val spaceDir = tempFolder.newFolder("base-${System.nanoTime()}")
    writeWorld(spaceDir, world)
    return spaceDir
  }

  private fun writeWorld(spaceDir: File, world: String) {
    val file = File(spaceDir, "etc/apk/world")
    val parent = file.parentFile
    parent?.mkdirs()
    file.writeText(world)
  }

  /** What `apk add wget` does to the record the next bump reads. */
  private fun appendUserPackage(spaceDir: File, name: String) {
    File(spaceDir, "etc/apk/world").appendText("$name\n")
  }
}
