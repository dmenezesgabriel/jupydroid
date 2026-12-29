package com.jupydroid.app.data.space

import com.jupydroid.app.data.disk.SPACE_CONFIG_FILE_NAME
import com.jupydroid.app.data.disk.deleteTreeUnlinkingLinks
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files

/** Outcome of [BaseSpaceInstaller.installIfNeeded]. */
data class InstalledSpace(
  val baseDir: File,
  val version: Int,
  val freshlyInstalled: Boolean,
  val entriesWritten: Int = 0,
)

/**
 * Unpacks the bundled base Space on first run, then gets out of the way.
 *
 * Idempotent through a stamp file holding the bundled version, the same trick as
 * Winlator's `.rfs_version`: re-running is free, and bumping [bundledVersion] in a
 * release replaces the old image, keeping the Space's own state.
 *
 * Under proot the image runs as built (ADR-0073), so an install is an extract, a sweep of
 * the links an older install made into `nativeLibraryDir`, and the kernelspec. Nothing a
 * Space runs may point outside it: proot translates every path it is handed into the
 * root, where a `nativeLibraryDir` target does not exist.
 *
 * ```
 * BaseSpaceInstaller(
 *   archive = { assets.open("spaces/base/rootfs-arm64-v8a.tzst") },
 *   baseDir = File(filesDir, "spaces/base"),
 * ).installIfNeeded()
 * ```
 */
class BaseSpaceInstaller internal constructor(
  private val archive: ArchiveSource,
  private val baseDir: File,
  private val bundledVersion: Int = BUNDLED_ROOTFS_VERSION,
  private val extractor: TarZstdExtractor = TarZstdExtractor(),
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
  private val apkWorldRecord: ApkWorldRecord = ApkWorldRecord(ioDispatcher),
) {
  suspend fun installIfNeeded(): InstalledSpace {
    val alreadyInstalled = isInstalled()
    val written = imageBytesFor(alreadyInstalled)
    sweepStaleScriptLinks()
    SpaceKernelSpec.install(baseDir, ioDispatcher)
    withContext(ioDispatcher) {
      // Every launch, not only a re-extract: a re-extract wipes dev-shm (it is not SPACE_STATE),
      // and an install from before it existed never had one - and proot's `-b` fails on a
      // missing source (ProotCommand.argv), with or without a server start to ensure() first.
      SpaceDirs(baseDir).ensure()
      SpacePipConfig.ensure(baseDir)
      SpaceOpencodeConfig.ensure(baseDir)
    }
    if (!alreadyInstalled) finishReplacement()
    return InstalledSpace(baseDir, bundledVersion, !alreadyInstalled, written)
  }

  /**
   * Whether the bundled image is in place. The stamp is written last, so a half extract reads false -
   * and the directory alone would not do: it exists before the image, holding the notebook
   * migration's own stamp. The replacement marker covers the one case the stamp cannot: a
   * replacement killed after the clear left the old stamp in place, and the next launch may carry
   * that same version again (a rollback or an interrupted downgrade). Then the stamp alone would
   * call the partial tree installed; the marker is written before the clear and removed only after
   * the new image and stamp are complete, so the next start retries instead.
   */
  suspend fun isInstalled(): Boolean = withContext(ioDispatcher) {
    val stamp = stampFile()
    if (!stamp.isFile) return@withContext false
    val text = stamp.readText()
    val trimmed = text.trim()
    val version = trimmed.toIntOrNull()
    val marker = File(baseDir, REPLACEMENT_MARKER_PATH)
    version == bundledVersion && !marker.exists()
  }

  /**
   * The console-script links an install from before proot left: `usr/local/bin` held one link
   * per script onto `bin/shebang-exec`, and neither name exists in the archive, so no re-extract
   * replaces them. [SHEBANG_EXEC_PATH] goes first, which is what makes the script links
   * dangling. Run on every launch, not only a re-extract: it is idempotent, and the walk is a
   * single directory.
   *
   * A user's own entry survives: a regular file is not a link, and a link that still resolves
   * inside the Space is not stale.
   */
  private suspend fun sweepStaleScriptLinks() = withContext(ioDispatcher) {
    File(baseDir, SHEBANG_EXEC_PATH).delete()
    val scriptDirectory = File(baseDir, CONSOLE_SCRIPT_DIR)
    val entries = scriptDirectory.listFiles() ?: emptyArray()
    val stale = entries.filter { it.isUnresolvedOrExternalLink() }
    stale.forEach { it.delete() }
  }

  /** A symlink whose target is gone or points out of the Space - the two shapes the surgery left. */
  private fun File.isUnresolvedOrExternalLink(): Boolean {
    if (!Files.isSymbolicLink(toPath())) return false
    val target = canonicalFile
    return !target.exists() || !target.path.startsWith(baseDir.canonicalPath + File.separator)
  }

  /**
   * Deletes the image an earlier version extracted, then extracts this one. An extract over the
   * old tree leaves every file only the old image had, so base held `tornado-6.5.7.dist-info`
   * beside `tornado-6.6.dist-info` and reported the old version. What survives is the Space's own
   * state ([SPACE_STATE]), plus `usr/local`, where no shipped image writes a file, while a program
   * installed into the rest of the rootfs is installed again, as after a restore (ADR-0107,
   * ADR-0231). Winlator clears its rootfs but `home` and the user's `opt` the same way
   * (`winlator@fb66541 app/src/main/java/com/winlator/xenvironment/RootFSInstaller.java`,
   * `clearRootDir`, `clearOptDir`).
   *
   * Around the clear and the extract, [ApkWorldRecord] records the packages the user added
   * through apk before the old world goes, then narrows them against the new image's world.
   */
  private suspend fun replaceImage(): Int = apkWorldRecord.aroundImageReplace(baseDir) {
    withContext(ioDispatcher) {
      writeReplacementMarker()
      clearImage()
    }
    extractor.extract(archive, baseDir)
  }

  /** Every top-level entry but the Space's own, and inside `usr` every entry but `local`. */
  private fun clearImage() {
    val entries = baseDir.listFiles()
    if (entries == null) return
    entries.forEach { entry ->
      if (entry.name in SPACE_STATE) return@forEach
      if (entry.name == USR_DIR) {
        deleteInsideUsrExceptLocal(entry)
        return@forEach
      }
      deleteTreeUnlinkingLinks(entry.toPath())
    }
  }

  /** `usr` itself is the image's; the Space's local hierarchy inside it is not (ADR-0231). */
  private fun deleteInsideUsrExceptLocal(usr: File) {
    if (!usr.isDirectory || Files.isSymbolicLink(usr.toPath())) {
      deleteTreeUnlinkingLinks(usr.toPath())
      return
    }
    val entries = usr.listFiles()
    if (entries == null) return
    val imageEntries = entries.filterNot { it.name == LOCAL_DIR }
    imageEntries.forEach { deleteTreeUnlinkingLinks(it.toPath()) }
  }

  /** What a fresh extract wrote, or none when the Space already carries [bundledVersion]. */
  private suspend fun imageBytesFor(alreadyInstalled: Boolean): Int {
    if (alreadyInstalled) return 0
    return replaceImage()
  }

  private suspend fun writeReplacementMarker() = withContext(ioDispatcher) {
    val marker = File(baseDir, REPLACEMENT_MARKER_PATH)
    val parent = marker.parentFile
    parent?.mkdirs()
    marker.writeText("")
  }

  /** Writes the stamp, then removes the marker last: a crash before this retries next start. */
  private suspend fun finishReplacement() = withContext(ioDispatcher) {
    val stamp = stampFile()
    val parent = stamp.parentFile
    parent?.mkdirs()
    stamp.writeText(bundledVersion.toString())
    File(baseDir, REPLACEMENT_MARKER_PATH).delete()
  }

  private fun stampFile(): File = File(baseDir, STAMP_PATH)

  private companion object {
    const val STAMP_PATH = ".jupydroid/rootfs-version"
    const val REPLACEMENT_MARKER_PATH = ".jupydroid/image-replacing"

    /**
     * Base's own top-level entries, which no image carries: workspace, the two interpreters' user
     * bases, proot's hard-link store, stamps, config. `usr/local` is kept too, inside `usr`, by
     * [clearImage] - the one directory the shipped image writes no file into (ADR-0231).
     *
     * `pkgs-gnu` is the gnu kernel's user base ([SPACE_GNU_PKGS_DIR], ADR-0166) and [
     * LINK2SYMLINK_DIR] is where `--link2symlink` keeps the file behind every faked hard link: home
     * holds the link alone, so deleting the store dangles every hard-linked file the user made -
     * a git repository's objects among them - while the image writes neither directory.
     */
    val SPACE_STATE = setOf(
      "home",
      "pkgs",
      SPACE_GNU_PKGS_DIR,
      LINK2SYMLINK_DIR,
      ".jupydroid",
      SPACE_CONFIG_FILE_NAME,
    )

    /** The image's own `usr`, whose children are replaced but for [LOCAL_DIR]. */
    const val USR_DIR = "usr"

    /** The Space's local hierarchy under `usr`, where an install like a Chat harness lands. */
    const val LOCAL_DIR = "local"

    /** `usr/local/bin/<script>` -> `bin/shebang-exec`: the trampoline only the surgery made. */
    const val SHEBANG_EXEC_PATH = "bin/shebang-exec"

    /** Empty in the image, so every link here is one the surgery or the user made. */
    const val CONSOLE_SCRIPT_DIR = "usr/local/bin"

    /** Bump when the bundled rootfs changes so installed Spaces are re-extracted. */
    const val BUNDLED_ROOTFS_VERSION = 31
  }
}
