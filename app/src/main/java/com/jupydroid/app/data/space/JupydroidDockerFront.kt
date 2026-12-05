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
 * The Space's `docker` front - a Docker-CLI-shaped script that lands its verbs on
 * proot-distro's `command_*` functions (`app/src/main/assets/space-tools/docker.py`). Its
 * engine binding, `docker_pd.py`, installs beside it: `docker.py` does `import docker_pd`,
 * which resolves from the script's own directory, so the pair must share `usr/local/bin`.
 *
 * Written on every Space start beside `jupydroid-proot`, so an APK update refreshes every
 * Space's copy the way it refreshes the shim - ADR-0089's atomic write, and POSIX 0755 on
 * the front because a terminal execs it.
 *
 * ```
 * JupydroidDockerFront.install(spaceDirIn(spacesDir, space.id), openAsset = context.assets::open)
 * ```
 */
object JupydroidDockerFront {
  private const val FRONT_PATH = "usr/local/bin/docker"
  private const val BINDING_PATH = "usr/local/bin/docker_pd.py"
  private val SCRIPT_ASSETS = mapOf(FRONT_PATH to "space-tools/docker.py", BINDING_PATH to "space-tools/docker_pd.py")

  /** Writes [spaceDir]'s `docker` executable and its engine binding - every call, like the shim. */
  suspend fun install(
    spaceDir: File,
    openAsset: (String) -> InputStream,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
  ) = withContext(ioDispatcher) {
    SCRIPT_ASSETS.forEach { (path, asset) ->
      val file = File(spaceDir, path)
      file.parentFile?.mkdirs()
      file.writeTextAtomically(scriptOf(asset, openAsset))
    }
    Files.setPosixFilePermissions(File(spaceDir, FRONT_PATH).toPath(), EXECUTABLE_SCRIPT_MODE)
  }

  /** An asset's bytes as the APK ships them; [openAsset] is `AssetManager.open`, injected for tests. */
  private fun scriptOf(asset: String, openAsset: (String) -> InputStream): String = try {
    openAsset(asset).use { it.readBytes().toString(Charsets.UTF_8) }
  } catch (failure: IOException) {
    throw IllegalStateException(
      "front script asset '$asset' is not in the APK; the Space's `docker` command ships beside it",
      failure,
    )
  }
}
