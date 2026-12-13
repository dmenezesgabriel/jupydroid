package com.jupydroid.app.data.space

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import java.io.File
import java.nio.file.Path

/**
 * Hands an archive's entries to [writers] writer coroutines at once, each over its own disjoint
 * paths, and joins the tree before answering.
 *
 * Three rules keep the tree the archive describes while several threads write it (ADR-0237):
 *
 * - **A path always lands on the same writer** - `hash(destination) % writers` - so an archive
 *   that lists a name twice still ends with the last entry's content, and two writers never write
 *   one file.
 * - **A symlink is applied before any entry written through it**: an entry whose parent chain
 *   passes through a link waits for that link, so it meets the real link exactly as it does in
 *   archive order - and a link that carries an entry out of the root is still refused (ADR-0207).
 *   The wait is per link and per entry, not per archive: the image's 513 links are leaves, and
 *   waiting at each of them would stop the decoder 513 times for nothing.
 * - **A hard link waits for the join**: it is materialised by copying its source, which another
 *   writer may still be writing; the links are applied in archive order once every writer is done.
 *
 * Nothing is written through a guard of its own: every writer asks the same [ArchiveContainment].
 *
 * ```
 * val fanOut = TarFanOut(targetDir.canonicalFile, writers = 4, scope, Dispatchers.IO)
 * fanOut.send(fileEntry, bytes)   // ... every entry the decoder reads
 * val written = fanOut.join()
 * ```
 */
internal class TarFanOut(
  private val root: File,
  writers: Int,
  scope: CoroutineScope,
  dispatcher: CoroutineDispatcher,
) {
  private val queues = List(writers) { Channel<TarStep>(STEPS_PER_WRITER) }

  /** The directories this extract makes, whichever writer makes one - what the entry count reads. */
  private val made = CreatedDirectories()

  private val counts: List<Deferred<Int>> =
    queues.map { queue -> scope.async(dispatcher) { TarEntryWriter(root, made).writeAll(queue) } }

  /** The queue a large file's header, chunks and end all go to, while it is being written. */
  private var openFile: Channel<TarStep>? = null

  private val deferredLinks = mutableListOf<TarArchiveEntry>()

  /** Symlinks whose writer has not answered yet, by the path they are created at. */
  private val pendingLinks = mutableListOf<PendingLink>()

  /** An entry that fits one step: its own bytes, or none for a directory or a link. */
  suspend fun send(entry: TarArchiveEntry, bytes: ByteArray?) {
    if (entry.isLink) {
      deferredLinks += entry
      return
    }
    if (entry.isSymbolicLink) {
      dispatchLink(entry)
      return
    }
    awaitLinksOver(entry)
    queueFor(entry).send(TarStep.Whole(entry, bytes))
  }

  /** The header of a file too large for one step; its chunks follow on the same queue. */
  suspend fun begin(entry: TarArchiveEntry) {
    awaitLinksOver(entry)
    val queue = queueFor(entry)
    openFile = queue
    queue.send(TarStep.Header(entry))
  }

  /** A piece of the open file's bytes. */
  suspend fun content(bytes: ByteArray) {
    val queue = requireNotNull(openFile) {
      "${bytes.size} content bytes arrived for no open entry; expected a header to have been sent first"
    }
    queue.send(TarStep.Content(bytes))
  }

  /** The end of the open file. */
  suspend fun end() {
    val queue = requireNotNull(openFile) {
      "an entry ended with no open entry; expected a header to have been sent first"
    }
    openFile = null
    queue.send(TarStep.End)
  }

  /**
   * Closes every queue, waits for every writer, applies the deferred hard links in archive order,
   * and answers how many entries the extract wrote.
   */
  suspend fun join(progress: TarProgress): Int {
    queues.forEach { it.close() }
    val written = counts.sumOf { it.await() }
    val links = TarEntryWriter(root, made)
    val linked = deferredLinks.count { links.writeOne(it) }
    progress.finish()
    return written + linked
  }

  /** A symlink: dispatched at once, applied by its writer, and awaited only where it is on a path. */
  private suspend fun dispatchLink(entry: TarArchiveEntry) {
    val applied = CompletableDeferred<Unit>()
    pendingLinks += PendingLink(destinationOf(entry), applied)
    queueFor(entry).send(TarStep.Link(entry, applied))
  }

  /** Waits for every link whose own path is a directory of [entry]'s, and forgets it. */
  private suspend fun awaitLinksOver(entry: TarArchiveEntry) {
    if (pendingLinks.isEmpty()) return
    val destination = destinationOf(entry)
    val carrying = pendingLinks.filter { it.isOver(destination) }
    for (link in carrying) link.await()
    pendingLinks.removeAll(carrying)
  }

  /**
   * The writer [entry] belongs to, decided by its destination path as the archive names it: the
   * same name always lands on the same writer, so a path the archive lists twice keeps its order.
   */
  private fun queueFor(entry: TarArchiveEntry): Channel<TarStep> = queues[queueIndexOf(destinationOf(entry))]

  /** The queue a normalised path belongs to, which its own name alone decides. */
  private fun queueIndexOf(destination: Path): Int {
    val name = destination.toString()
    return Math.floorMod(name.hashCode(), queues.size)
  }

  /** An entry's path as the archive names it, resolved inside the root and normalised. */
  private fun destinationOf(entry: TarArchiveEntry): Path {
    val rootPath = root.toPath()
    val named = rootPath.resolve(entry.name)
    return named.normalize()
  }

  /** A symlink dispatched to a writer, and the path it is created at. */
  private class PendingLink(private val path: Path, private val applied: CompletableDeferred<Unit>) {
    fun isOver(destination: Path): Boolean = destination.startsWith(path)

    suspend fun await() = applied.await()
  }

  private companion object {
    /** Four steps of at most 1 MiB per writer: in flight is bounded by the writers, not the image. */
    const val STEPS_PER_WRITER = 4
  }
}
