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
 * The hook that activates a project's environment when a terminal enters its folder.
 *
 * The file `ENV` names is sourced by an interactive `sh`; the zsh drop-in under
 * `/etc/zsh/zshrc.d/` is sourced by Alpine's own `/etc/zsh/zshrc`, which only interactive zsh
 * reads. Both are rewritten on every Space start, the way the kernelspec and `jupydroid-env` are,
 * so an APK update reaches Spaces already extracted.
 *
 * ```
 * JupydroidProjectEnv.install(spaceDir, openAsset = context.assets::open)
 * ```
 */
object JupydroidProjectEnv {
  /** The path `SpaceRuntime.environment` gives `ENV`, and where the sh hook is written. */
  const val HOOK_PATH = "usr/local/share/jupydroid/project-env.sh"

  private const val HOOK_ASSET = "space-tools/project-env.sh"
  private const val ZSH_DROP_IN_PATH = "etc/zsh/zshrc.d/jupydroid-project-env.zsh"
  private const val ZSH_DROP_IN_ASSET = "space-tools/project-env.zsh"
  private const val PIP_HINT_PATH = "usr/local/share/jupydroid/pip-hint.sh"
  private const val PIP_HINT_ASSET = "space-tools/pip-hint.sh"

  /** POSIX 0644: a sourced file is read, not exec'd. */
  private val READABLE_MODE: Set<PosixFilePermission> = setOf(
    PosixFilePermission.OWNER_READ,
    PosixFilePermission.OWNER_WRITE,
    PosixFilePermission.GROUP_READ,
    PosixFilePermission.OTHERS_READ,
  )

  /** Writes both hook files into [spaceDir], replacing whatever an earlier APK left. */
  suspend fun install(
    spaceDir: File,
    openAsset: (String) -> InputStream,
    ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
  ) = withContext(ioDispatcher) {
    write(File(spaceDir, HOOK_PATH), HOOK_ASSET, openAsset)
    write(File(spaceDir, ZSH_DROP_IN_PATH), ZSH_DROP_IN_ASSET, openAsset)
    write(File(spaceDir, PIP_HINT_PATH), PIP_HINT_ASSET, openAsset)
  }

  private fun write(file: File, asset: String, openAsset: (String) -> InputStream) {
    val parent = file.parentFile
    parent?.mkdirs()
    file.writeTextAtomically(scriptOf(asset, openAsset))
    val target = file.toPath()
    Files.setPosixFilePermissions(target, READABLE_MODE)
  }

  /** The asset's bytes as the APK ships them; [openAsset] is `AssetManager.open`, injected for tests. */
  private fun scriptOf(asset: String, openAsset: (String) -> InputStream): String = try {
    val stream = openAsset(asset)
    val bytes = stream.use { it.readBytes() }
    bytes.toString(Charsets.UTF_8)
  } catch (failure: IOException) {
    throw IllegalStateException(
      "project-environment asset '$asset' is not in the APK; the hook ships beside the Space tools",
      failure,
    )
  }
}
