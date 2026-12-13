package com.jupydroid.app.data.space

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.ReceiveChannel
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import java.io.File
import java.io.OutputStream

/**
 * What [TarFanOut]'s decoder hands one writer, in archive order for that writer. An entry whose
 * bytes fit one chunk - almost every entry in an image - crosses as one [Whole] step: each step is
 * a hand-off between two threads, and three per entry measured slower than not overlapping at all.
 * A larger file crosses as [Header], its [Content] chunks, then [End], so no file is ever held
 * whole. A [Link] is the one step the decoder waits for, because the entries after it may be
 * written through the link it creates.
 */
internal sealed interface TarStep {
  class Whole(val entry: TarArchiveEntry, val bytes: ByteArray?) : TarStep

  class Header(val entry: TarArchiveEntry) : TarStep

  class Content(val bytes: ByteArray) : TarStep

  object End : TarStep

  class Link(val entry: TarArchiveEntry, private val created: CompletableDeferred<Unit>) : TarStep {
    /** Tells the decoder the link is on disk, so the entries after it may be written through it. */
    fun applied() {
      created.complete(Unit)
    }
  }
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
 * val written = TarEntryWriter(targetDir.canonicalFile).writeAll(steps)
 * ```
 */
internal class TarEntryWriter(root: File, private val made: CreatedDirectories = CreatedDirectories()) {
  private val root = root.canonicalFile

  /** The entry being written: from its header to its end, or within one [TarStep.Whole]. */
  private class OpenEntry(val header: TarArchiveEntry, val destination: File, val begun: Boolean) {
    val name: String = header.name
  }

  private val containment = ArchiveContainment(root)

  private var current: OpenEntry? = null
  private var output: OutputStream? = null
  private var written = 0

  /** Returns the number of entries written. */
  suspend fun writeAll(steps: ReceiveChannel<TarStep>): Int {
    try {
      for (step in steps) apply(step)
    } finally {
      output?.close()
    }
    return written
  }

  /** Writes one entry by itself: how a hard link is materialised once every writer has joined. */
  fun writeOne(entry: TarArchiveEntry): Boolean {
    begin(entry)
    return finish()
  }

  private fun apply(step: TarStep) {
    when (step) {
      is TarStep.Whole -> applyWhole(step)
      is TarStep.Header -> begin(step.entry)
      is TarStep.Content -> outputFor(step.bytes).write(step.bytes)
      is TarStep.Link -> applyLink(step)
      is TarStep.End -> finish()
    }
  }

  private fun applyWhole(whole: TarStep.Whole) {
    begin(whole.entry)
    val bytes = whole.bytes
    bytes?.let { outputFor(it).write(it) }
    finish()
  }

  /** The decoder is waiting for the link: the next entry may be written through it. */
  private fun applyLink(link: TarStep.Link) {
    begin(link.entry)
    finish()
    link.applied()
  }

  private fun begin(header: TarArchiveEntry) {
    val destination = containment.destinationFor(header)
    ensureParent(destination)
    val begun = when (kindOf(header)) {
      EntryKind.DIRECTORY -> madeDirectory(destination)
      EntryKind.SYMLINK -> destination.linkTo(containment.targetFor(header))
      EntryKind.HARDLINK -> destination.copyFrom(containment.sourceFor(header))
      EntryKind.FILE -> true.also { output = destination.openReplacing() }
      null -> false
    }
    current = OpenEntry(header, destination, begun)
  }

  /**
   * Every directory on the entry's resolved path exists before it is written, whichever writer owns
   * one: an archive states a link before the directory it points into, and four writers mean that
   * directory may still be another writer's step.
   */
  private fun ensureParent(destination: File) {
    // The root entry's own parent is the app's space directory, which is not inside the root.
    if (destination == root) return
    val parent = destination.parentFile ?: return
    parent.ensureDirectoryInside(root, made)
  }

  /** A directory entry counts as written whether or not another entry made the directory first. */
  private fun madeDirectory(destination: File): Boolean {
    destination.ensureDirectoryInside(root, made)
    return made.holds(destination)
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
    "${bytes.size} content bytes arrived for '${current?.name}', which is not an open regular file"
  }

  private fun finish(): Boolean {
    output?.close()
    output = null
    val entry = current
    current = null
    if (entry == null || !entry.begun) return false
    val header = entry.header
    val destination = entry.destination
    if (header.isFile || header.isLink) {
      destination.keepExecutableBit(header)
      destination.keepModificationTime(header)
    }
    written++
    return true
  }
}
