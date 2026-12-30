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
 * The kernel provisioner's install: the server's site-packages gets the provisioner module and its
 * `jupyter_client.kernel_provisioners` dist-info, a per-Space directory beside it gets the zygote
 * module the provisioner puts on the zygote's `PYTHONPATH`, every Space start rewrites them whole,
 * and a missing asset fails loudly.
 */
class JupydroidKernelProvisionerTest {
  @get:Rule
  val tempFolder = TemporaryFolder()

  @Test
  fun install_writesTheProvisionerAndZygoteOutsideTheSharedGnuPayload() = runTest {
    val spaceDir = tempFolder.newFolder("space-1")
    val gnuPlaceholder = File(spaceDir, "opt/gnu").apply { mkdirs() }

    JupydroidKernelProvisioner.install(spaceDir, openAsset = ::asset)

    assertProvisionerFiles(spaceDir)
    assertTrue(
      "the shared gnu placeholder must stay untouched: '${gnuPlaceholder.path}'",
      isEmptyDirectory(gnuPlaceholder),
    )
  }

  private fun assertProvisionerFiles(spaceDir: File) {
    val serverSite = File(spaceDir, "usr/lib/python3.12/site-packages")
    val zygoteSite = File(serverSite, "jupydroid_zygote")
    val targets = mapOf(
      File(serverSite, "jupydroid_kernel_provisioner.py") to PROVISIONER,
      File(serverSite, "jupydroid_kernel_provisioner-0.1.0.dist-info/METADATA") to METADATA,
      File(serverSite, "jupydroid_kernel_provisioner-0.1.0.dist-info/entry_points.txt") to ENTRY_POINTS,
      File(zygoteSite, "jupydroid_kernel_zygote.py") to ZYGOTE,
    )
    targets.forEach { (file, expected) ->
      assertEquals(expected, file.readText())
      assertEquals(READABLE_MODE, Files.getPosixFilePermissions(file.toPath()))
    }
  }

  private fun isEmptyDirectory(directory: File): Boolean {
    val entries = directory.listFiles() ?: return false
    return entries.isEmpty()
  }

  @Test
  fun install_rewritesWhatAnOlderApkWrote() = runTest {
    val spaceDir = tempFolder.newFolder("space-1")
    val provisioner = File(spaceDir, "usr/lib/python3.12/site-packages/jupydroid_kernel_provisioner.py")
    val parent = provisioner.parentFile
    parent?.mkdirs()
    provisioner.writeText("old provisioner")

    JupydroidKernelProvisioner.install(spaceDir, openAsset = ::asset)

    assertEquals(PROVISIONER, provisioner.readText())
  }

  @Test
  fun install_refusesAnAssetTheApkDoesNotShip() = runTest {
    val spaceDir = tempFolder.newFolder("space-1")

    val failure = runCatching {
      JupydroidKernelProvisioner.install(spaceDir, openAsset = ::missingAsset)
    }.exceptionOrNull()

    assertTrue("expected IllegalStateException, was $failure", failure is IllegalStateException)
    val message = failure?.message
    assertTrue(
      "message must name the asset path, was '$message'",
      message?.contains("space-tools/jupydroid_kernel_provisioner.py") == true,
    )
  }

  private fun missingAsset(path: String): InputStream = throw FileNotFoundException(path)

  private fun asset(path: String): InputStream {
    val text = ASSETS.getValue(path)
    return text.byteInputStream()
  }

  private companion object {
    const val PROVISIONER = "class JupydroidZygoteProvisioner: ...\n"
    const val ZYGOTE = "def main() -> None: ...\n"
    const val METADATA = "Metadata-Version: 2.1\nName: jupydroid-kernel-provisioner\n"
    const val ENTRY_POINTS =
      "[jupyter_client.kernel_provisioners]\n" +
        "jupydroid-zygote = jupydroid_kernel_provisioner:JupydroidZygoteProvisioner\n"
    val ASSETS = mapOf(
      "space-tools/jupydroid_kernel_provisioner.py" to PROVISIONER,
      "space-tools/jupydroid_kernel_zygote.py" to ZYGOTE,
      "space-tools/jupydroid_kernel_provisioner.METADATA.txt" to METADATA,
      "space-tools/jupydroid_kernel_provisioner.entry_points.txt" to ENTRY_POINTS,
    )
    val READABLE_MODE = setOf(
      PosixFilePermission.OWNER_READ,
      PosixFilePermission.OWNER_WRITE,
      PosixFilePermission.GROUP_READ,
      PosixFilePermission.OTHERS_READ,
    )
  }
}
