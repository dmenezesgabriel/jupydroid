package com.jupydroid.app.data.space

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.zstandard.ZstdCompressorInputStream
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.InputStream
import kotlin.time.TimeSource

/**
 * **Where the rootfs extraction's time actually goes - measured, not guessed.**
 *
 * The cold-start timeline names `space.installing` → `server.starting` as its dominator.
 * This probe splits it on the device it is slow on: decompress+walk the tar (no writes),
 * the shipped serial [TarZstdExtractor.extract], the same serial walk through 1 MiB buffers
 * on both sides of the decoder, and a channel fan-out that keeps the decompressor serial but
 * hands each entry's bytes to N writer workers - which is the ceiling of the obvious fix,
 * measured before it is built.
 *
 * The gzip run measured decompress+walk 8.9 s, serial 12.0 s, fan-out 7.5-8.2 s:
 * the codec was the floor, so the archive is now zstd.
 *
 * `whatEachWriterCountCosts` weighs the **shipped** extractor at 1, 2, 4 and 6 writers over both
 * shipped blobs, which is the before (one ordered writer) and after (the count it ships with) of
 * ADR-0237 in one run, three times each.
 * The parallel probe's 13308 counts files only; the serial 15237 counts every tar
 * entry including directories and links.
 *
 * ```
 * ANDROID_SERIAL=TABLET_SERIAL ./gradlew :app:connectedDebugAndroidTest \
 *   -Pandroid.testInstrumentationRunnerArguments.class=com.jupydroid.app.data.space.ExtractProbeDeviceTest
 * ```
 */
@RunWith(AndroidJUnit4::class)
class ExtractProbeDeviceTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  @Before
  fun onlyWhereASpaceCanRun() {
    assumeTrue(
      "no rootfs ships for ${Build.SUPPORTED_ABIS.first()}, so there is no tarball to extract",
      runCatching { SpaceAbi.of(Build.SUPPORTED_ABIS.first()) }.isSuccess,
    )
  }

  private fun asset() = context.assets.open("spaces/base/rootfs-arm64-v8a.tzst")

  /** What a drain-only walk saw, so archives measured on different days can be compared. */
  private data class ArchiveShape(
    val entries: Int,
    val fileNames: List<String>,
    val fileBytes: Long,
    val seconds: Double,
  )

  /** Read+decompress only: the tar stream walked, every entry's bytes drained, nothing written. */
  private fun drainOnly(): ArchiveShape {
    var entries = 0
    val fileNames = mutableListOf<String>()
    var fileBytes = 0L
    val sink = ByteArray(READ_CHUNK)
    val start = TimeSource.Monotonic.markNow()
    TarArchiveInputStream(ZstdCompressorInputStream(asset().buffered())).use { tar ->
      while (true) {
        val entry = tar.nextEntry ?: break
        fileBytes += drainEntry(entry, tar, sink, fileNames)
        entries++
      }
    }
    return ArchiveShape(entries, fileNames, fileBytes, start.elapsedNow().inWholeMilliseconds / 1000.0)
  }

  /** One entry: its name when it is a file, and the bytes drained past it. */
  private fun drainEntry(
    entry: TarArchiveEntry,
    tar: TarArchiveInputStream,
    sink: ByteArray,
    fileNames: MutableList<String>,
  ): Long {
    if (!entry.isFile) return 0L
    fileNames += entry.name
    return drainBytes(tar, sink)
  }

  /** One entry's bytes, drained through [sink] until the read stops answering. */
  private fun drainBytes(tar: TarArchiveInputStream, sink: ByteArray): Long {
    var bytes = 0L
    while (true) {
      bytes += tar.read(sink).takeIf { it >= 0 } ?: break
    }
    return bytes
  }

  /** Every file the archive holds, created empty: what a write costs before its first byte. */
  private fun createEmpty(fileNames: List<String>, targetDir: File): Double {
    val start = TimeSource.Monotonic.markNow()
    for (name in fileNames) {
      val destination = File(targetDir, name)
      destination.parentFile?.mkdirs()
      destination.createNewFile()
    }
    return start.elapsedNow().inWholeMilliseconds / 1000.0
  }

  /**
   * The shipped walk's shape through 1 MiB buffers on both sides of the decoder: the cheapest
   * codec-side lever, measured before it is built. Files and directories only, so it is compared
   * with [drainOnly] and not with the shipped extractor's link handling.
   */
  private fun largeBufferExtract(targetDir: File): Pair<Int, Double> {
    val root = targetDir.canonicalFile
    val start = TimeSource.Monotonic.markNow()
    val decoded = ZstdCompressorInputStream(asset().buffered(READ_CHUNK)).buffered(READ_CHUNK)
    val written = TarArchiveInputStream(decoded).use { tar -> extractEach(tar, root) }
    return written to start.elapsedNow().inWholeMilliseconds / 1000.0
  }

  /** Every entry the walk hands over, written; the count it wrote. */
  private fun extractEach(tar: TarArchiveInputStream, root: File): Int {
    var files = 0
    while (true) {
      val entry = tar.nextEntry ?: break
      if (extractEntry(tar, root, entry)) files++
    }
    return files
  }

  /** One entry under [root]: a directory made, a file written; true when a file was written. */
  private fun extractEntry(tar: TarArchiveInputStream, root: File, entry: TarArchiveEntry): Boolean {
    val destination = File(root, entry.name)
    if (entry.isDirectory) destination.mkdirs()
    if (!entry.isFile) return false
    destination.parentFile?.mkdirs()
    destination.outputStream().use { tar.copyTo(it, READ_CHUNK) }
    return true
  }

  /** Decompress serially, hand each file's bytes to [workers] writer coroutines. */
  private suspend fun parallelWrites(workers: Int, targetDir: File): Pair<Int, Double> = coroutineScope {
    val root = targetDir.canonicalFile
    val queue = Channel<Pair<File, ByteArray>>(capacity = workers * 8)
    val start = TimeSource.Monotonic.markNow()
    val writers = (1..workers).map { launchWriter(queue) }
    val entries = sendFiles(queue, root)
    queue.close()
    writers.joinAll()
    entries to start.elapsedNow().inWholeMilliseconds / 1000.0
  }

  /** One writer: every file the decoder hands it, written under the path it names. */
  private fun CoroutineScope.launchWriter(queue: Channel<Pair<File, ByteArray>>) = launch(Dispatchers.IO) {
    for ((destination, bytes) in queue) {
      destination.parentFile?.mkdirs()
      destination.writeBytes(bytes)
    }
  }

  /** Decompress serially, handing each file under [root] to [queue]; the count it sent. */
  private suspend fun sendFiles(queue: Channel<Pair<File, ByteArray>>, root: File): Int =
    TarArchiveInputStream(ZstdCompressorInputStream(asset().buffered())).use { tar -> sendEntries(tar, root, queue) }

  private suspend fun sendEntries(tar: TarArchiveInputStream, root: File, queue: Channel<Pair<File, ByteArray>>): Int {
    var entries = 0
    while (true) {
      val entry = tar.nextEntry ?: break
      if (!entry.isFile) continue
      val destination = File(root, entry.name).normalize()
      val insideRoot = destination.toPath().startsWith(root.toPath())
      if (!insideRoot) continue
      queue.send(destination to tar.readBytes())
      entries++
    }
    return entries
  }

  /** The shipped path, verbatim. */
  private suspend fun serialExtract(targetDir: File): Pair<Int, Double> {
    val start = TimeSource.Monotonic.markNow()
    val written = TarZstdExtractor().extract({ asset() }, targetDir)
    return written to start.elapsedNow().inWholeMilliseconds / 1000.0
  }

  @Test
  fun whereTheExtractionTimeGoes() = runBlocking {
    val scratch = File(context.cacheDir, "extract-probe").apply {
      deleteRecursively()
      mkdirs()
    }
    val report = StringBuilder("== rootfs extraction split (arm64 tarball)\n")

    val shape = drainOnly()
    report.append(
      "decompress+walk only : ${"%.1f".format(shape.seconds)}s over ${shape.entries} entries " +
        "(${shape.fileNames.size} files, ${shape.fileBytes} bytes)\n",
    )

    val serialDir = File(scratch, "serial")
    val (wroteSerial, serialSeconds) = serialExtract(serialDir)
    serialDir.deleteRecursively()
    report.append("serial extract       : ${"%.1f".format(serialSeconds)}s ($wroteSerial written)\n")
    report.append("  of which writing   : ${"%.1f".format(serialSeconds - shape.seconds)}s\n")

    val emptyDir = File(scratch, "empty")
    report.append("empty files only     : ${"%.1f".format(createEmpty(shape.fileNames, emptyDir))}s\n")
    emptyDir.deleteRecursively()

    val largeDir = File(scratch, "large-buffers")
    val (wroteLarge, largeSeconds) = largeBufferExtract(largeDir)
    report.append("1 MiB buffers        : ${"%.1f".format(largeSeconds)}s ($wroteLarge files)\n")
    largeDir.deleteRecursively()

    for (workers in listOf(1, 4)) {
      val dir = File(scratch, "parallel-$workers")
      val (wrote, seconds) = parallelWrites(workers, dir)
      report.append("parallel writers=$workers : ${"%.1f".format(seconds)}s ($wrote written)\n")
      dir.deleteRecursively()
    }

    val out = File(context.getExternalFilesDir(null), "extract-probe.txt")
    out.writeText(report.toString())
    android.util.Log.i(SPACE_LOG_TAG, report.toString())
    scratch.deleteRecursively()

    // The probe's job is to print the split; fail only if it produced nonsense.
    assertTrue("tarball had no file entries", shape.fileNames.size > 1000)
  }

  /**
   * What each writer count costs on the shipped extractor, over the image and the glibc overlay:
   * the one-writer row is the ordered extract that shipped before ADR-0237, and the row the
   * extractor's own constant names is what a Space pays now.
   */
  @Test
  fun whatEachWriterCountCosts() = runBlocking {
    val report = StringBuilder("== the shipped extractor at ${WRITER_COUNTS.joinToString(", ")} writers\n")
    for (blob in SHIPPED_BLOBS) reportBlob(blob, report)
    writeReport("extract-writers.txt", report.toString())
  }

  /** One blob's row per writer count, each the median of [PROBE_RUNS] interleaved readings. */
  private suspend fun reportBlob(blob: String, report: StringBuilder) {
    for ((writers, runs) in interleavedRunsOf(blob)) report.append(row("$blob writers=$writers", runs))
  }

  /**
   * [PROBE_RUNS] rounds over every writer count, the order rotated a count per round, so neither
   * drift nor the writeback the previous run left is charged to one count alone: the first run of
   * a round pays for the last one's dirty pages, and a fixed order would always charge the same one.
   */
  private suspend fun interleavedRunsOf(blob: String): Map<Int, List<Long>> {
    val runs = WRITER_COUNTS.associateWith { mutableListOf<Long>() }
    repeat(PROBE_RUNS) { round ->
      val rotated = WRITER_COUNTS.drop(round % WRITER_COUNTS.size) + WRITER_COUNTS.take(round % WRITER_COUNTS.size)
      for (writers in rotated) runs.getValue(writers) += extractOnce(blob, writers)
    }
    return runs
  }

  /** One extract of [blob] by the shipped extractor at [writers], its scratch tree deleted after. */
  private suspend fun extractOnce(blob: String, writers: Int): Long {
    val target = File(context.cacheDir, "writers-$writers").apply {
      deleteRecursively()
      mkdirs()
    }
    val start = TimeSource.Monotonic.markNow()
    TarZstdExtractor(writers = writers).extract({ openAsset(blob) }, target)
    val elapsed = start.elapsedNow().inWholeMilliseconds
    target.deleteRecursively()
    return elapsed
  }

  /** The bundled archive at [blob], opened fresh for each extract. */
  private fun openAsset(blob: String): InputStream {
    val assets = context.assets
    return assets.open(blob)
  }

  private fun writeReport(name: String, report: String) {
    File(context.getExternalFilesDir(null), name).writeText(report)
    android.util.Log.i(SPACE_LOG_TAG, report)
  }

  private companion object {
    const val READ_CHUNK = 1 shl 20

    /** One ordered writer - what shipped before ADR-0237 - then the counts a fan-out can have. */
    val WRITER_COUNTS = listOf(1, 2, 4, 6)

    val SHIPPED_BLOBS = listOf("spaces/base/rootfs-arm64-v8a.tzst", "spaces/gnu/gnu-arm64-v8a.tzst")
  }
}
