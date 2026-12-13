package com.jupydroid.app.data.space

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorInputStream
import java.io.File
import java.io.InputStream

/** Opens the rootfs archive: an APK asset on device, a byte array in tests. */
fun interface ArchiveSource {
  fun open(): InputStream
}

/**
 * Unpacks a `docker export | zstd` tarball into a directory.
 *
 * zstd rather than gzip: decompressing the 82 MB arm64 tarball was ~9 s of
 * single-threaded CPU on the tablet - the floor no write-side optimisation can
 * go under. Winlator's rootfs installer runs the same
 * archive shape through the same two libraries.
 *
 * The decode is one coroutine and the writes are [writers] of them, over disjoint paths
 * ([TarFanOut]): on the tablet, writing the image's bytes costs about twice what decoding them
 * does (`ExtractProbeDeviceTest`), and one writer left every thread but one waiting on `/data`.
 * Content crosses in pieces of at most [CHUNK_BYTES], so what is in flight stays a few MiB however
 * large a file the image carries.
 *
 * An entry's owner-executable bit survives the extract, because a Space runs under proot
 * (ADR-0073), which checks that bit where the kernel would: `/bin/sh` without it is refused
 * before proot's loader is ever reached.
 *
 * ```
 * val written = TarZstdExtractor().extract({ assets.open("spaces/base/rootfs-arm64-v8a.tzst") }, baseDir)
 * ```
 */
class TarZstdExtractor(
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
  private val writers: Int = EXTRACT_WRITERS,
) {
  /**
   * Returns the number of entries this extract wrote: every file, link and directory admitted by
   * the archive, where a directory counts when the extract created it - not when it was already on
   * disk, and not only when the archive's own entry is what made it. The count therefore answers the
   * same whichever writer reaches a name first (ADR-0237).
   *
   * [onProgress] gets the fraction of the archive consumed so far, after each entry - the
   * stream's own `available()` answers both the total and how much of it is left, so progress
   * needs no second pass over the bytes. A source that cannot say its length emits nothing.
   */
  suspend fun extract(source: ArchiveSource, targetDir: File, onProgress: suspend (Float) -> Unit = {}): Int =
    withContext(ioDispatcher) {
      targetDir.mkdirs()
      extractInto(source, targetDir, onProgress)
    }

  /** The writers live in this scope, so a failure in one of them cancels the decode and the rest. */
  private suspend fun extractInto(source: ArchiveSource, targetDir: File, onProgress: suspend (Float) -> Unit): Int =
    coroutineScope {
      val progress = TarProgress(onProgress, this)
      val fanOut = TarFanOut(targetDir.canonicalFile, writers, this, ioDispatcher)
      decodeAll(source, fanOut, progress)
      fanOut.join(progress)
    }

  /** Reads every entry of [source] into [fanOut], offering the archive's fraction after each. */
  private suspend fun decodeAll(source: ArchiveSource, fanOut: TarFanOut, progress: TarProgress) {
    val raw = source.open()
    try {
      val total = raw.available().takeIf { it > 0 }?.toFloat()
      val consumed = progressReader(raw, total)
      TarArchiveInputStream(ZstdCompressorInputStream(raw.buffered())).use { tar ->
        decode(tar, fanOut, progress, consumed)
      }
    } finally {
      raw.close()
    }
  }

  /** The fraction of [raw] consumed so far, or null when the stream cannot state its length. */
  private fun progressReader(raw: InputStream, total: Float?): () -> Float? =
    { total?.let { ((it - raw.available()) / it).coerceIn(0f, 1f) } }

  private suspend fun decode(
    tar: TarArchiveInputStream,
    fanOut: TarFanOut,
    progress: TarProgress,
    consumed: () -> Float?,
  ) {
    while (true) {
      val entry = tar.nextEntry ?: break
      sendEntry(tar, entry, fanOut)
      progress.offer(consumed())
    }
  }

  /** A large file crosses as a header, its chunks and its end; anything else crosses as one step. */
  private suspend fun sendEntry(tar: TarArchiveInputStream, entry: TarArchiveEntry, fanOut: TarFanOut) {
    if (entry.isRegularFile && entry.size > CHUNK_BYTES) {
      fanOut.begin(entry)
      sendInChunks(tar, entry, fanOut)
      fanOut.end()
      return
    }
    fanOut.send(entry, entry.readContent(tar))
  }

  /** An entry's own bytes, or none when it carries none - a directory, a link or a device node. */
  private fun TarArchiveEntry.readContent(tar: TarArchiveInputStream): ByteArray? {
    if (!isRegularFile) return null
    return tar.readChunk(size.toInt())
  }

  private suspend fun sendInChunks(tar: TarArchiveInputStream, entry: TarArchiveEntry, fanOut: TarFanOut) {
    var remaining = entry.size
    while (remaining > 0) {
      val chunk = tar.readChunk(minOf(remaining, CHUNK_BYTES.toLong()).toInt())
      if (chunk.isEmpty()) return
      fanOut.content(chunk)
      remaining -= chunk.size
    }
  }

  /** Up to [size] bytes of the current entry: fewer only where the entry itself ends short. */
  private fun TarArchiveInputStream.readChunk(size: Int): ByteArray {
    val chunk = ByteArray(size)
    var filled = 0
    while (filled < size) {
      val read = read(chunk, filled, size - filled)
      if (read < 0) break
      filled += read
    }
    return chunk.takeIf { filled == size } ?: chunk.copyOf(filled)
  }

  private companion object {
    const val CHUNK_BYTES = 1024 * 1024

    /**
     * How many writers unpack an archive. Four is what the tablet answered when the probe weighed
     * 1, 2, 4 and 6 over both shipped blobs; `/data`'s write bandwidth is shared, so more writers
     * bought nothing (ADR-0237).
     */
    const val EXTRACT_WRITERS = 4
  }
}
