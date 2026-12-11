package com.jupydroid.app.data.space

import kotlinx.coroutines.channels.ReceiveChannel
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import java.io.File
import java.io.OutputStream
import java.nio.file.Files

/**
 * What [TarZstdExtractor]'s decoder hands its writer, in archive order. An entry whose bytes fit
 * one chunk - almost every entry in an image - crosses as one [Whole] step: each step is a hand-off
 * between two threads, and three per entry measured slower than not overlapping at all. A larger
 * file crosses as [Header], its [Content] chunks, then [End], so no file is ever held whole.
 * `consumedFraction` is how much of the compressed archive had been read by the entry's end (null
 * when the archive cannot say its length).
 */
internal sealed interface TarStep {
  class Whole(val entry: TarArchiveEntry, val bytes: ByteArray?, val consumedFraction: Float?) : TarStep

  class Header(val entry: TarArchiveEntry) : TarStep

  class Content(val bytes: ByteArray) : TarStep

  class End(val consumedFraction: Float?) : TarStep
}

/**
 * An entry whose bytes are its own content, as opposed to a directory or a link. `isFile` alone is
 * "not a directory" (`TarArchiveEntry.isFile`, commons-compress 1.27.1): it answers true for a
 * FIFO and for a character or block device too, and a Space needs none of those - under proot they
 * cannot be created usefully, and a docker export of the rootfs carries none.
 */
internal val TarArchiveEntry.isRegularFile: Boolean
  get() = isFile && !isFIFO && !isCharacterDevice && !isBlockDevice && !isLink && !isSymbolicLink

/**
 * Applies [TarStep]s to the tree under [root], one entry at a time and in the order the archive
 * lists them - which is what lets a hard link be materialised by copying a file the archive wrote
 * before it (ADR-0012). Every entry is written only where [ArchiveContainment] admits it, so a
 * link cannot carry a later entry out of the Space (ADR-0207). Single use: one instance per
 * extract.
 *
 * ```
 * val written = TarEntryWriter(targetDir.canonicalFile).writeAll(steps, onProgress)
 * ```
 */
internal class TarEntryWriter(root: File) {
  /** The entry being written: from its header to its end, or within one [TarStep.Whole]. */
  private class OpenEntry(val header: TarArchiveEntry, val destination: File, val begun: Boolean)

  private val containment = ArchiveContainment(root)

  private var current: OpenEntry? = null
  private var output: OutputStream? = null
  private var written = 0

  /**
   * Returns the number of entries written; [onProgress] gets each written entry's consumed
   * fraction, once that entry is on disk.
   */
  suspend fun writeAll(steps: ReceiveChannel<TarStep>, onProgress: suspend (Float) -> Unit): Int {
    try {
      for (step in steps) apply(step, onProgress)
    } finally {
      output?.close()
    }
    return written
  }

  private suspend fun apply(step: TarStep, onProgress: suspend (Float) -> Unit) {
    /** A finished entry's consumed fraction, when the archive could state one. */
    suspend fun reportFinishedEntry(consumedFraction: Float?) {
      if (!finish()) return
      consumedFraction?.let { onProgress(it) }
    }

    /** A small file's whole body in one step: its header, its bytes, then the progress it earned. */
    suspend fun applyWhole(whole: TarStep.Whole) {
      begin(whole.entry)
      val bytes = whole.bytes
      bytes?.let { outputFor(it).write(it) }
      reportFinishedEntry(whole.consumedFraction)
    }

    when (step) {
      is TarStep.Whole -> applyWhole(step)
      is TarStep.Header -> begin(step.entry)
      is TarStep.Content -> outputFor(step.bytes).write(step.bytes)
      is TarStep.End -> reportFinishedEntry(step.consumedFraction)
    }
  }

  private fun begin(header: TarArchiveEntry) {
    val destination = containment.destinationFor(header)
    val begun = when (kindOf(header)) {
      EntryKind.DIRECTORY -> destination.mkdirs()
      EntryKind.SYMLINK -> destination.linkTo(containment.targetFor(header))
      EntryKind.HARDLINK -> destination.copyFrom(containment.sourceFor(header))
      EntryKind.FILE -> true.also { output = destination.openReplacing() }
      null -> false
    }
    current = OpenEntry(header, destination, begun)
  }

  /** The first kind whose test holds; a FIFO or a device node is none of them and is skipped. */
  private fun kindOf(header: TarArchiveEntry): EntryKind? {
    val match = EntryKind.entries.firstOrNull { kind -> kind.matches(header) }
    return match
  }

  /** One row per kind of entry an archive can hand the writer - a new kind is a row, not a branch. */
  private enum class EntryKind(val matches: (TarArchiveEntry) -> Boolean) {
    DIRECTORY({ header -> header.isDirectory }),
    SYMLINK({ header -> header.isSymbolicLink }),
    HARDLINK({ header -> header.isLink }),
    FILE({ header -> header.isRegularFile }),
  }

  private fun outputFor(bytes: ByteArray): OutputStream = requireNotNull(output) {
    "${bytes.size} content bytes arrived for '${current?.header?.name}', which is not an open regular file"
  }

  private fun finish(): Boolean {
    output?.close()
    output = null
    val entry = current?.takeIf { it.begun }
    current = null
    if (entry == null) return false
    val header = entry.header
    val destination = entry.destination
    if (header.isFile || header.isLink) {
      destination.keepExecutableBit(header)
      destination.keepModificationTime(header)
    }
    written++
    return true
  }

  /** Owner only: a Space's files belong to the app's one uid, so group and other bits mean nothing. */
  private fun File.keepExecutableBit(entry: TarArchiveEntry) {
    if (entry.mode and OWNER_EXECUTE != 0) setExecutable(true, true)
  }

  /**
   * The archive's own second, restored after the bytes are written.
   *
   * CPython validates a timestamp `__pycache__` entry against its source's mtime and a second's
   * difference is a mismatch (PEP 552, https://peps.python.org/pep-0552/). An extract that stamps
   * every file with its own time therefore invalidates every cache the image ships, and each import
   * recompiles its source instead of loading it - a Space's boot does that for the whole of
   * `jupyter_server` and its extensions.
   */
  private fun File.keepModificationTime(entry: TarArchiveEntry) {
    val modified = entry.lastModifiedDate ?: return
    setLastModified(modified.time)
  }

  private companion object {
    const val OWNER_EXECUTE = 0b001_000_000
  }

  private fun File.openReplacing(): OutputStream {
    parentFile?.mkdirs()
    // Replace, never write through: on a re-extract this entry may be the loader symlink
    // into nativeLibraryDir, which an app update has just left dangling. Opening that for
    // write follows the link and fails with ENOENT.
    delete()
    return outputStream()
  }

  // java.nio rather than android.system.Os: identical behaviour, available since
  // API 26 (we require 32), and it runs in plain JVM unit tests.
  private fun File.linkTo(linkName: String): Boolean {
    parentFile?.mkdirs()
    delete() // re-running the install must not fail on an existing link
    Files.createSymbolicLink(toPath(), File(linkName).toPath())
    return true
  }

  private fun File.copyFrom(source: File): Boolean {
    parentFile?.mkdirs()
    source.copyTo(this, overwrite = true)
    return true
  }
}
