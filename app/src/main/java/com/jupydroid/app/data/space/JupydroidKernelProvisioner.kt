package com.jupydroid.app.data.space

import com.jupydroid.app.data.disk.writeTextAtomically
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermission

/**
 * The zygote kernel provisioner: the `jupyter_client.kernel_provisioners` entry point and the
 * module it forks kernels from.
 *
 * The default kernelspec names `jupydroid-zygote` (`SpaceKernelSpec.install`). The server's
 * site-packages gets the provisioner module and its dist-info so jupyter_client discovers the
 * entry point, and the `jupydroid_zygote` directory beside them gets the zygote module the
 * provisioner puts on the zygote's `PYTHONPATH`. That directory is per-Space and writable: the
 * gnu interpreter's own site-packages lives under `/opt/gnu`, which is a read-only shared store
 * bound over a placeholder since ADR-0238. Rewritten on every Space start beside
 * [SpaceKernelSpec.install], so an APK update reaches Spaces extracted by an older build
 * (ADR-0089) with no rootfs bump.
 *
 * ```
 * JupydroidKernelProvisioner.install(spaceDirIn(spacesDir, space.id), openAsset = context.assets::open)
 * ```
 */
object JupydroidKernelProvisioner {
  private const val SERVER_SITE_PACKAGES = "usr/lib/python3.12/site-packages"
  private const val ZYGOTE_MODULE_DIR = "$SERVER_SITE_PACKAGES/jupydroid_zygote"
  private const val DIST_INFO = "jupydroid_kernel_provisioner-0.1.0.dist-info"

  /** Target path inside the Space to the APK asset it is written from. */
  private val ASSETS = mapOf(
    "$SERVER_SITE_PACKAGES/jupydroid_kernel_provisioner.py" to
      "space-tools/jupydroid_kernel_provisioner.py",
    "$SERVER_SITE_PACKAGES/$DIST_INFO/METADATA" to
      "space-tools/jupydroid_kernel_provisioner.METADATA.txt",
    "$SERVER_SITE_PACKAGES/$DIST_INFO/entry_points.txt" to
      "space-tools/jupydroid_kernel_provisioner.entry_points.txt",
    "$ZYGOTE_MODULE_DIR/jupydroid_kernel_zygote.py" to "space-tools/jupydroid_kernel_zygote.py",
  )

  /** POSIX 0644: Python modules are imported, never exec'd. */
  private val READABLE_MODE: Set<PosixFilePermission> = setOf(
    PosixFilePermission.OWNER_READ,
    PosixFilePermission.OWNER_WRITE,
    PosixFilePermission.GROUP_READ,
    PosixFilePermission.OTHERS_READ,
  )

  /** Writes every provisioner file into [spaceDir], replacing whatever an earlier APK left. */
  suspend fun install(
    spaceDir: File,
    openAsset: (String) -> InputStream,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
  ) = withContext(ioDispatcher) {
    ASSETS.forEach { (path, asset) ->
      val file = File(spaceDir, path)
      val parent = file.parentFile
      parent?.mkdirs()
      file.writeTextAtomically(scriptOf(asset, openAsset))
      val target = file.toPath()
      Files.setPosixFilePermissions(target, READABLE_MODE)
    }
  }

  /** The asset's bytes as the APK ships them; [openAsset] is `AssetManager.open`, injected for tests. */
  private fun scriptOf(asset: String, openAsset: (String) -> InputStream): String = try {
    val bytes = openAsset(asset).use { stream -> stream.readBytes() }
    bytes.toString(Charsets.UTF_8)
  } catch (failure: IOException) {
    throw IllegalStateException(
      "kernel provisioner asset '$asset' is not in the APK; the provisioner ships beside the Space tools",
      failure,
    )
  }
}
