package com.jupydroid.app.data.space

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.FileNotFoundException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission

/**
 * The shim's install: the script bytes land at `usr/local/bin/jupydroid-proot` executable, a
 * rewrite replaces them whole, and an asset the APK does not ship is a loud failure rather than
 * an empty shim.
 */
class JupydroidProotShimTest {
  @get:Rule
  val tempFolder = TemporaryFolder()

  @Test
  fun install_writesTheScriptExecutableWhereTheTerminalFindsIt() = runTest {
    val spaceDir = tempFolder.newFolder("space-1")

    JupydroidProotShim.install(spaceDir, openAsset = { SCRIPT.toByteArray().inputStream() })

    val shim = File(spaceDir, "usr/local/bin/jupydroid-proot")
    assertEquals(SCRIPT, shim.readText())
    assertEquals(HELPER_MODE, Files.getPosixFilePermissions(shim.toPath()))
  }

  /**
   * proot-distro execs its proot under a login env that strips `JUPYDROID_SPACE_ID`, so the
   * id must also live where a stripped env cannot lose it: the Space's rootfs. The shim reads
   * `etc/jupydroid/space-id` when the variable is absent
   * (`app/src/main/assets/space-tools/jupydroid_proot.py`).
   */
  @Test
  fun install_writesTheSpaceIdWhereAStrippedEnvCanStillFindIt() = runTest {
    val spaceDir = tempFolder.newFolder("space-1")

    JupydroidProotShim.install(spaceDir, openAsset = { SCRIPT.toByteArray().inputStream() })

    assertEquals("space-1", File(spaceDir, "etc/jupydroid/space-id").readText())
  }

  /** Every Space start rewrites the shim, so an APK update reaches Spaces already extracted. */
  @Test
  fun install_rewritesAnOlderScript() = runTest {
    val spaceDir = tempFolder.newFolder("space-1")
    JupydroidProotShim.install(spaceDir, openAsset = { "old script".toByteArray().inputStream() })

    JupydroidProotShim.install(spaceDir, openAsset = { SCRIPT.toByteArray().inputStream() })

    val shim = File(spaceDir, "usr/local/bin/jupydroid-proot")
    assertEquals(SCRIPT, shim.readText())
    assertEquals(HELPER_MODE, Files.getPosixFilePermissions(shim.toPath()))
  }

  @Test
  fun install_refusesAnAssetTheApkDoesNotShip() = runTest {
    val spaceDir = tempFolder.newFolder("space-1")

    val failure = runCatching {
      JupydroidProotShim.install(spaceDir, openAsset = ::missingAsset)
    }.exceptionOrNull()

    assertTrue("expected IllegalStateException, was $failure", failure is IllegalStateException)
    assertTrue(
      "message must name the asset path, was '${failure?.message}'",
      failure?.message?.contains("space-tools/jupydroid_proot.py") == true,
    )
  }

  /** The APK reading an asset it does not ship: an install must refuse it, naming the path. */
  private fun missingAsset(path: String): InputStream = throw FileNotFoundException(path)

  private companion object {
    const val SCRIPT = "#!/usr/bin/env python3\nprint('hi')\n"

    val HELPER_MODE = setOf(
      PosixFilePermission.OWNER_READ,
      PosixFilePermission.OWNER_WRITE,
      PosixFilePermission.OWNER_EXECUTE,
      PosixFilePermission.GROUP_READ,
      PosixFilePermission.GROUP_EXECUTE,
      PosixFilePermission.OTHERS_READ,
      PosixFilePermission.OTHERS_EXECUTE,
    )
  }
}
