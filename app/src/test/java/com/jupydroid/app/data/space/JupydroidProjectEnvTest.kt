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
 * The project-environment hook's install: the `sh` file `ENV` names and the zsh drop-in Alpine's
 * `/etc/zsh/zshrc` sources, both written on every Space start so an APK update reaches Spaces
 * already extracted.
 */
class JupydroidProjectEnvTest {
  @get:Rule val tempFolder = TemporaryFolder()

  @Test
  fun install_writesTheShHookAndTheZshDropIn() = runTest {
    val spaceDir = tempFolder.newFolder("space-1")

    JupydroidProjectEnv.install(spaceDir, openAsset = ::asset)

    val hook = File(spaceDir, "usr/local/share/jupydroid/project-env.sh")
    assertEquals(SH_HOOK, hook.readText())
    val dropIn = File(spaceDir, "etc/zsh/zshrc.d/jupydroid-project-env.zsh")
    assertEquals(ZSH_DROP_IN, dropIn.readText())
    val notice = File(spaceDir, "usr/local/share/jupydroid/pip-hint.sh")
    assertEquals(PIP_HINT, notice.readText())
    assertEquals(READABLE_MODE, Files.getPosixFilePermissions(hook.toPath()))
    assertEquals(READABLE_MODE, Files.getPosixFilePermissions(dropIn.toPath()))
    assertEquals(READABLE_MODE, Files.getPosixFilePermissions(notice.toPath()))
  }

  @Test
  fun install_rewritesWhatAnOlderApkWrote() = runTest {
    val spaceDir = tempFolder.newFolder("space-1")
    JupydroidProjectEnv.install(spaceDir, openAsset = { "old".byteInputStream() })

    JupydroidProjectEnv.install(spaceDir, openAsset = ::asset)

    assertEquals(SH_HOOK, File(spaceDir, "usr/local/share/jupydroid/project-env.sh").readText())
  }

  @Test
  fun install_refusesAnAssetTheApkDoesNotShip() = runTest {
    val spaceDir = tempFolder.newFolder("space-1")

    val failure = runCatching {
      JupydroidProjectEnv.install(spaceDir, openAsset = ::missingAsset)
    }.exceptionOrNull()

    assertTrue("expected IllegalStateException, was $failure", failure is IllegalStateException)
    val message = failure?.message
    assertTrue(
      "message must name the asset path, was '$message'",
      message?.contains("space-tools/project-env.sh") == true,
    )
  }

  private fun missingAsset(path: String): InputStream = throw FileNotFoundException(path)

  private companion object {
    const val SH_HOOK = "#!/bin/sh\necho hi\n"
    const val ZSH_DROP_IN = ". /usr/local/share/jupydroid/project-env.sh\n"
    const val PIP_HINT = "#!/bin/sh\npip() { :; }\n"
    val ASSETS = mapOf(
      "space-tools/project-env.sh" to SH_HOOK,
      "space-tools/project-env.zsh" to ZSH_DROP_IN,
      "space-tools/pip-hint.sh" to PIP_HINT,
    )

    private fun asset(path: String): InputStream {
      val text = ASSETS.getValue(path)
      return text.byteInputStream()
    }

    val READABLE_MODE = setOf(
      PosixFilePermission.OWNER_READ,
      PosixFilePermission.OWNER_WRITE,
      PosixFilePermission.GROUP_READ,
      PosixFilePermission.OTHERS_READ,
    )
  }
}
