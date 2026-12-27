package com.jupydroid.app.data.space

import com.jupydroid.app.data.disk.deleteTreeUnlinkingLinks
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The gnu interpreter payload a Space gains beside its musl rootfs: the pinned CPython at
 * `opt/gnu/python`, the glibc runtime files at `usr/lib/aarch64-linux-gnu`, its loader at
 * `lib/ld-linux-aarch64.so.1`, and the kernel stack inside the CPython's own prefix
 * (ADR-0166), all extracted once into the device-shared [SpaceGnuStore] beside the Spaces.
 *
 * Each Space keeps empty placeholder entries under the payload's paths, which proot binds the
 * store over ([SpaceGnuStore.bindArguments]): a new Space extracts nothing here, and a Space
 * installed before the store has its local payload replaced by those placeholders, reclaiming
 * the 172 MB. The Space's own `pip.conf` stays its own, migrated to
 * [GnuPipConfig.PIP_CONF_PATH] and bound over the shared copy.
 *
 * ```
 * SpaceGnuImageInstaller(archive = { assets.open("spaces/gnu/gnu-arm64-v8a.tzst") })
 *   .ensureInstalled(spaceDirIn(spacesDir(context), space.id))
 * ```
 */
class SpaceGnuImageInstaller(
  private val archive: ArchiveSource,
  private val bundledVersion: Int = BUNDLED_GNU_VERSION,
  private val extractor: TarZstdExtractor = TarZstdExtractor(),
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
  /**
   * Ensures the shared store carries [bundledVersion] and leaves [spaceDir] with placeholders
   * where its local payload was, returning the entries the store extract wrote - 0 when there was
   * nothing to extract. The Space's pip.conf is ensured and rescued from a pre-shared install.
   */
  suspend fun ensureInstalled(spaceDir: File): Int = installLock.withLock {
    withContext(ioDispatcher) {
      val store = SpaceGnuStore.beside(spaceDir)
      val written = ensureStore(store)
      GnuPipConfig.ensure(spaceDir)
      replaceLocalPayloadWithPlaceholders(spaceDir)
      stampSpace(spaceDir)
      written
    }
  }

  /** Extracts the store only when its version or interpreter is missing, replacing it whole. */
  private suspend fun ensureStore(store: SpaceGnuStore): Int {
    if (store.installedVersion() == bundledVersion && store.hasPayload()) return 0
    val storeDirectory = store.directory
    val staging = File(storeDirectory.parentFile, SpaceGnuStore.STAGING_DIRECTORY_NAME)
    deleteTreeUnlinkingLinks(staging.toPath())
    try {
      val written = extractor.extract(archive, staging)
      stampFile(File(staging, SpaceGnuStore.STAMP_PATH)).writeText(bundledVersion.toString())
      deleteTreeUnlinkingLinks(storeDirectory.toPath())
      require(staging.renameTo(store.directory)) {
        "could not move the gnu payload into place: '$staging' -> '${store.directory}'"
      }
      return written
    } finally {
      deleteTreeUnlinkingLinks(staging.toPath())
    }
  }

  /**
   * A Space from before the shared store still carries `opt/gnu`, the multiarch libs and the
   * loader. Whatever is not already the placeholder tree is deleted and the placeholders rebuilt;
   * `GnuPipConfig` has already copied an edited pip.conf out of `opt/gnu` (ADR-0073, ADR-0166).
   */
  private fun replaceLocalPayloadWithPlaceholders(spaceDir: File) {
    ensurePlaceholderDirectory(File(spaceDir, "usr/lib/aarch64-linux-gnu"), ::isEmptyDirectory)
    ensurePlaceholderDirectory(File(spaceDir, "opt/gnu"), ::isGnuPlaceholderTree)
    ensureGnuPipPlaceholder(File(spaceDir, "opt/gnu/python/pip.conf"))
    ensurePlaceholderFile(File(spaceDir, "lib/ld-linux-aarch64.so.1"))
  }

  /** Replaces [directory] with an empty one unless [isPlaceholder] already says it is that tree. */
  private fun ensurePlaceholderDirectory(directory: File, isPlaceholder: (File) -> Boolean) {
    if (directory.isDirectory && isPlaceholder(directory)) return
    deleteTreeUnlinkingLinks(directory.toPath())
    check(directory.mkdirs()) { "could not create '$directory': expected a directory" }
  }

  /** `opt/gnu` is the placeholder tree when it holds only the nested pip.conf placeholder. */
  private fun isGnuPlaceholderTree(gnu: File): Boolean {
    val children = gnu.list()
    if (children == null || children.toList() != listOf("python")) return false
    val python = File(gnu, "python")
    val pipChildren = python.list()
    return python.isDirectory &&
      pipChildren != null &&
      pipChildren.toList() == listOf("pip.conf") &&
      isEmptyPlaceholderFile(File(python, "pip.conf"))
  }

  private fun isEmptyDirectory(directory: File): Boolean {
    if (!directory.isDirectory) return false
    val children = directory.list()
    return children != null && children.isEmpty()
  }

  /** The nested bind needs its guest path to exist in the Space root; an empty file is enough. */
  private fun ensureGnuPipPlaceholder(placeholder: File) {
    ensureParentDirectories(placeholder)
    if (isEmptyPlaceholderFile(placeholder)) return
    deleteTreeUnlinkingLinks(placeholder.toPath())
    check(placeholder.createNewFile()) { "could not create '$placeholder': expected an empty placeholder file" }
  }

  private fun ensurePlaceholderFile(placeholder: File) {
    if (isEmptyPlaceholderFile(placeholder)) return
    deleteTreeUnlinkingLinks(placeholder.toPath())
    ensureParentDirectories(placeholder)
    check(placeholder.createNewFile()) { "could not create '$placeholder': expected an empty placeholder file" }
  }

  private fun ensureParentDirectories(file: File) {
    val parent = file.parentFile ?: return
    parent.mkdirs()
  }

  private fun isEmptyPlaceholderFile(file: File): Boolean =
    file.isFile && file.length() == 0L && !java.nio.file.Files.isSymbolicLink(file.toPath())

  private fun stampSpace(spaceDir: File) {
    stampFile(File(spaceDir, SpaceGnuStore.STAMP_PATH)).writeText(bundledVersion.toString())
  }

  private fun stampFile(file: File): File = file.apply { parentFile?.mkdirs() }

  private companion object {
    /**
     * One install across every Space start in this process: two Spaces starting together must not
     * both extract into the staging directory. Each check-then-extract is short because the store
     * is installed once per payload version.
     */
    val installLock = Mutex()

    /** Bump when the bundled gnu payload changes so the store is re-extracted once. */
    const val BUNDLED_GNU_VERSION = 5
  }
}
