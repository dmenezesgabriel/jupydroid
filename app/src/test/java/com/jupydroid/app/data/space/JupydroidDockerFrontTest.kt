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
 * The `docker` front's install: `usr/local/bin/docker` lands executable with its engine-binding
 * module beside it (`docker.py` does `import docker_pd`, resolved from the script's directory),
 * a rewrite replaces both whole, and an asset the APK does not ship is a loud failure.
 */
class JupydroidDockerFrontTest {
  @get:Rule
  val tempFolder = TemporaryFolder()

  @Test
  fun install_writesTheFrontAndItsEngineBindingWhereTheTerminalFindsThem() = runTest {
    val spaceDir = tempFolder.newFolder("space-1")

    JupydroidDockerFront.install(spaceDir, openAsset = { assetBytes(it).inputStream() })

    val front = File(spaceDir, "usr/local/bin/docker")
    assertEquals(FRONT_SCRIPT, front.readText())
    assertEquals(HELPER_MODE, Files.getPosixFilePermissions(front.toPath()))
    assertEquals(ENGINE_SCRIPT, File(spaceDir, "usr/local/bin/docker_pd.py").readText())
  }

  /** Every Space start rewrites the pair, so an APK update reaches Spaces already extracted. */
  @Test
  fun install_rewritesAnOlderFront() = runTest {
    val spaceDir = tempFolder.newFolder("space-1")
    JupydroidDockerFront.install(spaceDir, openAsset = { "old script".toByteArray().inputStream() })

    JupydroidDockerFront.install(spaceDir, openAsset = { assetBytes(it).inputStream() })

    assertEquals(FRONT_SCRIPT, File(spaceDir, "usr/local/bin/docker").readText())
    assertEquals(ENGINE_SCRIPT, File(spaceDir, "usr/local/bin/docker_pd.py").readText())
  }

  @Test
  fun install_refusesAnAssetTheApkDoesNotShip() = runTest {
    val spaceDir = tempFolder.newFolder("space-1")

    val failure = runCatching {
      JupydroidDockerFront.install(spaceDir, openAsset = ::missingAsset)
    }.exceptionOrNull()

    assertTrue("expected IllegalStateException, was $failure", failure is IllegalStateException)
    assertTrue(
      "message must name the asset path, was '${failure?.message}'",
      failure?.message?.contains("space-tools/docker.py") == true,
    )
  }

  /** The APK reading an asset it does not ship: an install must refuse it, naming the path. */
  private fun missingAsset(path: String): InputStream = throw FileNotFoundException(path)

  private fun assetBytes(path: String): ByteArray = SCRIPTS[path]?.toByteArray() ?: throw FileNotFoundException(path)

  private companion object {
    const val FRONT_SCRIPT = "#!/usr/bin/env python3\n# the front\n"
    const val ENGINE_SCRIPT = "# docker_pd\n"
    val SCRIPTS = mapOf(
      "space-tools/docker.py" to FRONT_SCRIPT,
      "space-tools/docker_pd.py" to ENGINE_SCRIPT,
    )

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
