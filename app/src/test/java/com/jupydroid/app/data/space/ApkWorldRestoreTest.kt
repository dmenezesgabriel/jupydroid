@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.data.space

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/**
 * What the first start after an image replacement does with the record [ApkWorldRecord] leaves:
 * one `apk add` per name, a name leaving the record only once apk exited 0, and a failure kept for
 * the next start (ADR-0231).
 */
class ApkWorldRestoreTest {
  @get:Rule val tempFolder = TemporaryFolder()

  private val record = ApkWorldRecord()
  private val restore = ApkWorldRestore(record)

  @Test
  fun restorePending_addsEachRecordedPackageAndClearsTheRecord() = runTest {
    val spaceDir = spaceWithPending("tree", "wget")
    val ran = mutableListOf<String>()

    restore.restorePending(spaceDir, run = { script ->
      ran += script
      ProcessOutcome(0, "")
    })

    assertEquals(listOf("apk add --no-cache tree", "apk add --no-cache wget"), ran)
    assertTrue(pendingNames(spaceDir).isEmpty())
  }

  @Test
  fun restorePending_runsNothingWhenNoPackageIsPending() = runTest {
    val spaceDir = tempFolder.newFolder("base")
    val ran = mutableListOf<String>()

    restore.restorePending(spaceDir, run = { script ->
      ran += script
      ProcessOutcome(0, "")
    })

    assertTrue(ran.isEmpty())
  }

  /** One name the repositories no longer carry must not keep the others from coming back. */
  @Test
  fun restorePending_keepsOnlyThePackageApkCouldNotAdd() = runTest {
    val spaceDir = spaceWithPending("tree", "gone")
    val log = RecordingSpaceLifecycleLog()
    val refused = mapOf("apk add --no-cache gone" to ProcessOutcome(1, "ERROR: unable to select packages"))

    restore.restorePending(spaceDir, run = { script -> refused[script] ?: ProcessOutcome(0, "") }, log = log)

    assertEquals(setOf("gone"), pendingNames(spaceDir))
    val stages = log.stages
    assertEquals("apk restore failed", stages.single())
    val fields = log.fieldsOf("apk restore failed")
    assertEquals("gone", fields["package"])
    assertEquals("1", fields["exitCode"])
    assertEquals("ERROR: unable to select packages", fields["output"])
  }

  @Test
  fun restorePending_keepsThePackageWhenItsShellCannotRun() = runTest {
    val spaceDir = spaceWithPending("tree")
    val log = RecordingSpaceLifecycleLog()

    restore.restorePending(spaceDir, run = { throw IOException("proot is not on this device") }, log = log)

    assertEquals(setOf("tree"), pendingNames(spaceDir))
    assertEquals(listOf("apk restore could not run tree"), log.failures)
  }

  @Test
  fun restorePending_reportsThePackagesItAdded() = runTest {
    val spaceDir = spaceWithPending("tree")
    val log = RecordingSpaceLifecycleLog()

    restore.restorePending(spaceDir, run = { ProcessOutcome(0, "") }, log = log)

    val stages = log.stages
    assertEquals("apk restore finished", stages.single())
    val fields = log.fieldsOf("apk restore finished")
    assertEquals("tree", fields["packages"])
  }

  @Test
  fun restorePendingInBackground_leavesTheCallerFreeUntilThePackagesAreBack() = runTest {
    val spaceDir = spaceWithPending("tree")
    val backgroundRestore = ApkWorldRestore(ApkWorldRecord(StandardTestDispatcher(testScheduler)))
    val scope = CoroutineScope(StandardTestDispatcher(testScheduler))
    var added = false

    backgroundRestore.restorePendingInBackground(scope, spaceDir, run = {
      added = true
      ProcessOutcome(0, "")
    })

    assertFalse("the start waited for the install", added)
    advanceUntilIdle()
    assertTrue(added)
    assertTrue(pendingNames(spaceDir).isEmpty())
  }

  private suspend fun pendingNames(spaceDir: File): Set<String> {
    val pending = record.pending(spaceDir)
    return pending.names
  }

  /** The record a completed image replacement leaves, produced the way the installer produces it. */
  private suspend fun spaceWithPending(vararg names: String): File {
    val spaceDir = spaceWithWorld((listOf("busybox") + names).joinToString("\n", postfix = "\n"))
    record.aroundImageReplace(spaceDir) { writeWorld(spaceDir, "busybox\n") }
    return spaceDir
  }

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
}
