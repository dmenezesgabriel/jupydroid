package com.jupydroid.app.data.space

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The first start after a bump launches the recorded `apk add` restore in the background, beside
 * the server start whose `prepareWritableDirs` clears the Space's `tmp/`. Its proot must not write
 * `tmp/proot-*` into the directory that clear empties while the restore is still running.
 */
class ApkRestoreScratchTest {
  @get:Rule val tempFolder = TemporaryFolder()

  @Test
  fun apkRestoreUsesItsOwnScratchDirectoryNotTheServersTemporaryDirectory() {
    val spaceDir = tempFolder.newFolder("base")
    val env = apkRestoreEnvironment(spaceDir)
    val scratch = File(spaceDir, APK_RESTORE_SCRATCH_DIR)

    assertEquals(scratch.path, env["PROOT_TMP_DIR"])
    assertEquals("/$APK_RESTORE_SCRATCH_DIR", env["TMPDIR"])
    assertEquals("/$APK_RESTORE_SCRATCH_DIR/sigsys.log", env["JUPYDROID_SIGSYS_LOG"])
    assertFalse(scratch.startsWith(File(spaceDir, "tmp")))
  }

  @Test
  fun aLiveApkRestoreProotDirectorySurvivesTheServerStartsTemporaryClear() {
    val spaceDir = tempFolder.newFolder("base")
    val active = File(spaceDir, "$APK_RESTORE_SCRATCH_DIR/proot-4242-abc")
    active.mkdirs()
    File(active, "socket").writeText("live")
    val dirs = SpaceDirs(spaceDir)
    dirs.ensure()
    val temporary = dirs.tmp
    val dead = File(temporary, "proot-1-dead")
    dead.mkdirs()
    File(temporary, "sigsys.log").writeText("old")

    dirs.clearScratch()

    assertTrue("the server start must not touch the restore proot scratch", File(active, "socket").isFile)
    val leftovers = temporary.listFiles()
    assertEquals(emptyList<File>(), leftovers!!.toList())
  }
}
