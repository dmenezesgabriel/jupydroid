package com.jupydroid.app.data.space

import com.jupydroid.app.data.disk.writeTextAtomically
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files

/**
 * The Space's `jupydroid-proot` shim - what proot-distro's `PD_PROOT_BIN` runs where a
 * nested proot is impossible: it asks the app's [SocketProotLauncherService] to spawn the
 * proot beside the Space instead of inside it
 * (`app/src/main/assets/space-tools/jupydroid_proot.py`).
 *
 * Written on every Space start beside `jupydroid-env`, so an APK update refreshes every
 * Space's copy the way it refreshes the helper - ADR-0089's atomic write, and POSIX 0755
 * because proot-distro execs it.
 *
 * ```
 * JupydroidProotShim.install(spaceDirIn(spacesDir, space.id), openAsset = context.assets::open)
 * ```
 */
object JupydroidProotShim {
  private const val SHIM_PATH = "usr/local/bin/jupydroid-proot"
  private const val SCRIPT_ASSET = "space-tools/jupydroid_proot.py"

  /**
   * Where the shim looks up the Space's id when `JUPYDROID_SPACE_ID` never reached it:
   * proot-distro execs its proot under a clean login env (proot-distro@f8abdd9
   * `proot_distro/commands/login/__init__.py`), so only a file inside the rootfs carries
   * the id through. The directory name is the id - `spaceDirIn` files a Space under
   * `spaces/<id>` (SpacesDirectory.kt).
   */
  private const val SPACE_ID_PATH = "etc/jupydroid/space-id"

  /** Writes [spaceDir]'s `jupydroid-proot` executable - every call, like the env helper. */
  suspend fun install(
    spaceDir: File,
    openAsset: (String) -> InputStream,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
  ) = withContext(ioDispatcher) {
    val shim = File(spaceDir, SHIM_PATH)
    shim.parentFile?.mkdirs()
    shim.writeTextAtomically(scriptOf(openAsset))
    Files.setPosixFilePermissions(shim.toPath(), EXECUTABLE_SCRIPT_MODE)
    val idFile = File(spaceDir, SPACE_ID_PATH)
    idFile.parentFile?.mkdirs()
    idFile.writeTextAtomically(spaceDir.name)
  }

  /** The shim's script bytes as the APK ships them; [openAsset] is `AssetManager.open`, injected for tests. */
  private fun scriptOf(openAsset: (String) -> InputStream): String = try {
    openAsset(SCRIPT_ASSET).use { it.readBytes().toString(Charsets.UTF_8) }
  } catch (failure: IOException) {
    throw IllegalStateException(
      "shim script asset '$SCRIPT_ASSET' is not in the APK; the Space's PD_PROOT_BIN ships beside it",
      failure,
    )
  }
}
