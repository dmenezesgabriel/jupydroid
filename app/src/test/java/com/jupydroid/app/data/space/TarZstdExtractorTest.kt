package com.jupydroid.app.data.space

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import kotlin.random.Random
import kotlin.time.Duration.Companion.seconds

class TarZstdExtractorTest {
  @get:Rule val tempFolder = TemporaryFolder()

  private val extractor = TarZstdExtractor()

  @Test
  fun extract_writesRegularFilesAndDirectories() = runTest {
    val archive = tarZst {
      directory("usr/bin")
      file("usr/bin/hello", "#!/bin/sh\n")
    }
    val target = tempFolder.newFolder("rootfs")

    val count = extractor.extract({ archive.inputStream() }, target)

    assertEquals("#!/bin/sh\n", File(target, "usr/bin/hello").readText())
    assertTrue(File(target, "usr/bin").isDirectory)
    assertEquals(2, count)
  }

  @Test
  fun extract_recreatesSymlinksRatherThanCopyingTargets() = runTest {
    val archive = tarZst {
      file("usr/lib/libz.so.1.2.13", "payload")
      symlink(name = "usr/lib/libz.so.1", target = "libz.so.1.2.13")
    }
    val target = tempFolder.newFolder("rootfs")

    extractor.extract({ archive.inputStream() }, target)

    val link = File(target, "usr/lib/libz.so.1")
    assertTrue("expected a symlink at $link", link.isSymlink())
    assertEquals("payload", link.readText())
  }

  /** Docker exports hardlink duplicate files; the rootfs must still contain the bytes. */
  @Test
  fun extract_materialisesHardLinks() = runTest {
    val archive = tarZst {
      file("bin/first", "shared")
      hardlink(name = "bin/second", target = "bin/first")
    }
    val target = tempFolder.newFolder("rootfs")

    extractor.extract({ archive.inputStream() }, target)

    assertEquals("shared", File(target, "bin/second").readText())
  }

  /**
   * Regression: the app-update path. A previous install left `lib/ld-musl-aarch64.so.1`
   * symlinked into nativeLibraryDir, and an app update moves that directory - so at
   * re-extract time the link dangles. Writing through it fails with ENOENT because the
   * old target's directory is gone, which crash-looped the app on the first bundled
   * rootfs bump. Replace the entry, never write through it.
   */
  @Test
  fun extract_replacesADanglingSymlinkLeftByAPreviousInstall() = runTest {
    val target = tempFolder.newFolder("rootfs")
    val stale = File(target, "lib/ld-musl-aarch64.so.1").apply { parentFile!!.mkdirs() }
    Files.createSymbolicLink(stale.toPath(), File("/data/app/gone-on-update/lib/arm64/libloader.so").toPath())
    val archive = tarZst { file("lib/ld-musl-aarch64.so.1", "fresh loader") }

    extractor.extract({ archive.inputStream() }, target)

    assertTrue("expected the dangling link to be replaced by a real file", !stale.isSymlink())
    assertEquals("fresh loader", stale.readText())
  }

  /**
   * An entry kind the Space needs none of is skipped, not fatal: a docker export of a rootfs
   * carries no character device, block device or FIFO, and one arriving must not stop the extract
   * of the entries around it.
   */
  @Test
  fun extract_skipsAnEntryKindTheSpaceNeedsNoneOf() = runTest {
    val archive = tarZst {
      fifo("dev/fifo")
      file("usr/bin/hello", "#!/bin/sh\n")
    }
    val target = tempFolder.newFolder("rootfs")

    val count = extractor.extract({ archive.inputStream() }, target)

    assertFalse("a FIFO must not be created", File(target, "dev/fifo").exists())
    assertEquals("#!/bin/sh\n", File(target, "usr/bin/hello").readText())
    assertEquals(1, count)
  }

  /** proot checks the executable bit where the kernel would, so the archive's own mode must survive. */
  @Test
  fun extract_keepsTheOwnerExecutableBitOfAnExecutableEntry() = runTest {
    val archive = tarZst {
      file("bin/busybox", "elf", mode = 0b111_101_101)
      file("etc/motd", "hi", mode = 0b110_100_100)
    }
    val target = tempFolder.newFolder("rootfs")

    extractor.extract({ archive.inputStream() }, target)

    assertTrue("bin/busybox lost its executable bit", File(target, "bin/busybox").canExecute())
    assertFalse("etc/motd gained an executable bit", File(target, "etc/motd").canExecute())
  }

  /** A docker export hardlinks duplicate executables, and the copy runs as the original does. */
  @Test
  fun extract_keepsTheExecutableBitOfAMaterialisedHardLink() = runTest {
    val archive = tarZst {
      file("usr/bin/python3.12", "elf", mode = 0b111_101_101)
      hardlink(name = "usr/bin/python3", target = "usr/bin/python3.12", mode = 0b111_101_101)
    }
    val target = tempFolder.newFolder("rootfs")

    extractor.extract({ archive.inputStream() }, target)

    assertTrue("usr/bin/python3 lost its executable bit", File(target, "usr/bin/python3").canExecute())
  }

  /** A crafted archive must not be able to write outside the Space directory. */
  @Test
  fun extract_rejectsPathsEscapingTheTargetDirectory() = runTest {
    val archive = tarZst { file("../escaped", "nope") }
    val target = tempFolder.newFolder("rootfs")
    val source = ArchiveSource { archive.inputStream() }

    try {
      extractor.extract(source, target)
      fail("expected the traversing entry to be rejected")
    } catch (e: IllegalArgumentException) {
      assertTrue("message must name the entry, was '${e.message}'", e.message!!.contains("../escaped"))
    }
  }

  /**
   * The message an extract of [archive] is refused with, after proving nothing reached [escaped] -
   * the file a link out of the root would carry a later entry to. Fails where the extract is
   * accepted, and where it writes outside the root and only then refuses.
   */
  private suspend fun refusalOf(archive: ByteArray, target: File, escaped: File? = null): String {
    val refusal = runCatching { extractor.extract({ archive.inputStream() }, target) }.exceptionOrNull()
    if (escaped != null) assertFalse("nothing may be written outside the Space: '$escaped' exists", escaped.exists())
    assertTrue("expected the extract to be refused, got $refusal", refusal is IllegalArgumentException)
    val reported = (refusal as IllegalArgumentException).message
    return reported.orEmpty()
  }

  /**
   * A link the archive plants must not point out of the Space: the host follows its target, and
   * `../../outside` is a host path, not a guest one (ADR-0207).
   */
  @Test
  fun extract_rejectsASymlinkWhoseTargetLeavesTheRoot() = runTest {
    val archive = tarZst { symlink(name = "escape", target = "../../outside") }
    val target = tempFolder.newFolder("rootfs")

    val message = refusalOf(archive, target)

    assertFalse("the escaping link must not be created", File(target, "escape").isSymlink())
    assertTrue("message must name the link, was '$message'", message.contains("escape"))
    assertTrue("message must name the target, was '$message'", message.contains("../../outside"))
  }

  /**
   * The escape the whole guard exists for: a link whose target the archive states as an absolute
   * path is guest-rooted and created as stated, so the *next* entry is what must be refused - its
   * name resolves inside the root lexically while the host walks the link out of it (ADR-0207).
   */
  @Test
  fun extract_refusesAnEntryWrittenThroughALinkThatLeavesTheRoot() = runTest {
    val outside = tempFolder.newFolder("outside")
    val archive = tarZst {
      symlink(name = "carrier", target = outside.canonicalPath)
      file("carrier/payload", "escaped")
    }
    val target = tempFolder.newFolder("rootfs")
    val escaped = File(outside, "payload")

    val message = refusalOf(archive, target, escaped)

    assertTrue("message must name the entry, was '$message'", message.contains("carrier/payload"))
  }

  /**
   * The tree a previous extract left can carry the carrier too, so the guard reads the tree it
   * writes into and not only the archive it is handed.
   */
  @Test
  fun extract_refusesAnEntryWrittenThroughALinkAPreviousExtractLeft() = runTest {
    val target = tempFolder.newFolder("rootfs")
    val outside = tempFolder.newFolder("outside")
    val carrier = File(target, "carrier")
    Files.createSymbolicLink(carrier.toPath(), File("../outside").toPath())
    val archive = tarZst { file("carrier/payload", "escaped") }
    val escaped = File(outside, "payload")

    val message = refusalOf(archive, target, escaped)

    assertTrue("message must name the entry, was '$message'", message.contains("carrier/payload"))
  }

  /**
   * The image's links are guest-rooted - `bin/cat -> /bin/busybox` is 307 of the shipped 513 - so
   * an absolute target is created as the archive states it and proot resolves it inside the Space.
   */
  @Test
  fun extract_keepsAnAbsoluteSymlinkTarget() = runTest {
    val archive = tarZst { symlink(name = "bin/cat", target = "/bin/busybox") }
    val target = tempFolder.newFolder("rootfs")

    extractor.extract({ archive.inputStream() }, target)

    val link = File(target, "bin/cat")
    assertTrue("expected a symlink at $link", link.isSymlink())
    assertEquals("/bin/busybox", Files.readSymbolicLink(link.toPath()).toString())
  }

  /**
   * An entry's own second survives the extract: CPython validates a timestamp `__pycache__` entry
   * against its source's mtime, so an extraction-time mtime makes every cache the image ships stale
   * and recompiles the module on the device.
   */
  @Test
  fun extract_restoresEachEntrysOwnModificationTime() = runTest {
    val archive = tarZst {
      file("usr/lib/python3.12/site-packages/fast.py", "x = 1\n", modified = 1_600_000_000)
      file("usr/lib/python3.12/site-packages/slow.py", "y = 2\n", modified = 1_500_000_000)
    }
    val target = tempFolder.newFolder("rootfs")

    extractor.extract({ archive.inputStream() }, target)

    val fast = File(target, "usr/lib/python3.12/site-packages/fast.py")
    val slow = File(target, "usr/lib/python3.12/site-packages/slow.py")
    assertEquals("the archive's own second must survive the extract", 1_600_000_000_000, fast.lastModified())
    assertEquals("each entry keeps its own second, not the extract's", 1_500_000_000_000, slow.lastModified())
  }

  /** Climbing is not leaving: 467 shipped links reach their target through `..` and stay inside. */
  @Test
  fun extract_keepsARelativeSymlinkTargetThatClimbsButStaysInsideTheRoot() = runTest {
    val archive = tarZst {
      file("bin/busybox", "elf")
      symlink(name = "usr/lib/libz.so", target = "../../bin/busybox")
    }
    val target = tempFolder.newFolder("rootfs")

    extractor.extract({ archive.inputStream() }, target)

    val link = File(target, "usr/lib/libz.so")
    assertTrue("expected a symlink at $link", link.isSymlink())
    assertEquals("elf", link.readText())
  }

  /**
   * A tree split across writers still lands whole: every entry is written, whichever writer took it,
   * and the extract answers only once all of them are done.
   */
  @Test
  fun extract_writesEveryEntryWhenTheTreeIsSplitAcrossWriters() = runTest {
    val archive = tarZst { splitTree(SPLIT_ENTRIES) }
    val target = tempFolder.newFolder("rootfs")

    val count = extractor.extract({ archive.inputStream() }, target)

    assertEquals(SPLIT_ENTRIES, count)
    repeat(SPLIT_ENTRIES) { index ->
      assertEquals("content $index", File(target, "usr/lib/pkg$index/file$index").readText())
    }
  }

  /** Docker exports occasionally list a path twice; the archive's last word is the tree's. */
  @Test
  fun extract_keepsTheLastEntryWhenTheArchiveListsAPathTwice() = runTest {
    val archive = tarZst {
      file("etc/motd", "first")
      file("etc/motd", "second")
    }
    val target = tempFolder.newFolder("rootfs")

    extractor.extract({ archive.inputStream() }, target)

    assertEquals("second", File(target, "etc/motd").readText())
  }

  /**
   * A hard link is materialised by copying its source, so it needs the source on disk first - and a
   * fan-out that hands the two to different writers cannot promise that from archive order alone.
   */
  @Test
  fun extract_materialisesAHardLinkWhoseSourceTheArchiveListsLater() = runTest {
    val archive = tarZst {
      hardlink(name = "bin/second", target = "bin/first")
      file("bin/first", "shared")
    }
    val target = tempFolder.newFolder("rootfs")

    extractor.extract({ archive.inputStream() }, target)

    assertEquals("shared", File(target, "bin/second").readText())
  }

  /** The same hazard in the shape the payloads have: the source is large, so it is still being written. */
  @Test
  fun extract_materialisesAHardLinkWhoseSourceIsStillBeingWritten() = runTest {
    val payload = Random(IN_FLIGHT_SEED).nextBytes(IN_FLIGHT_ENTRY_BYTES)
    val archive = tarZst {
      file("bin/first", payload)
      hardlink(name = "bin/second", target = "bin/first")
    }
    val target = tempFolder.newFolder("rootfs")

    val writers = TarZstdExtractor(writers = 4)
    writers.extract({ archive.inputStream() }, target)

    val materialised = File(target, "bin/second")
    val bytes = materialised.readBytes()
    assertTrue("the hard link lost its source's bytes", bytes.contentEquals(payload))
  }

  /**
   * An archive link whose target stays inside the root carries the entries after it: they are
   * written where the link points, so the link has to exist before they are dispatched.
   */
  @Test
  fun extract_landsAnEntryUnderAnInRootLinkWhereThatLinkPoints() = runTest {
    val archive = tarZst {
      directory("usr/lib")
      symlink(name = "usr/lib2", target = "../usr/lib")
      file("usr/lib2/moved", "through the link")
    }
    val target = tempFolder.newFolder("rootfs")

    extractor.extract({ archive.inputStream() }, target)

    assertTrue("usr/lib2 must stay the archive's link", File(target, "usr/lib2").isSymlink())
    assertEquals("through the link", File(target, "usr/lib/moved").readText())
  }

  /**
   * A link whose target directory is made by a *later* entry. One writer makes the order the
   * archive's own, so the bad interleaving - the link applied, its target still absent - is forced
   * rather than scheduled; with four writers any of them may own the directory, and one did.
   */
  @Test
  fun extract_landsAnEntryUnderALinkWhoseTargetIsMadeByALaterEntry() = runTest {
    val archive = tarZst {
      symlink(name = "usr/lib2", target = "../usr/lib")
      file("usr/lib2/moved", "through the link")
      directory("usr/lib")
    }
    val target = tempFolder.newFolder("rootfs")

    TarZstdExtractor(writers = 1).extract({ archive.inputStream() }, target)

    assertTrue("usr/lib2 must stay the archive's link", File(target, "usr/lib2").isSymlink())
    assertEquals("through the link", File(target, "usr/lib/moved").readText())
  }

  /**
   * A directory entry an earlier entry has already made, which is what any writer may leave behind
   * for the directory's own writer. The count states how many entries the archive wrote, so it must
   * not fall because the directory was already there.
   */
  @Test
  fun extract_countsADirectoryAnEarlierEntryAlreadyMade() = runTest {
    val archive = tarZst {
      file("usr/bin/hello", "#!/bin/sh\n")
      directory("usr/bin")
    }
    val target = tempFolder.newFolder("rootfs")

    val count = TarZstdExtractor(writers = 1).extract({ archive.inputStream() }, target)

    assertTrue(File(target, "usr/bin").isDirectory)
    assertEquals("both entries were written", 2, count)
  }

  /**
   * The fraction reported is of the *compressed* stream consumed: it is the one denominator the
   * archive answers for free, so progress needs no second pass over it.
   */
  @Test
  fun extract_reportsARisingFractionOfTheArchiveConsumed() = runTest {
    val archive = tarZst {
      file("usr/bin/a", "aaa")
      file("usr/bin/b", "bbb")
      file("usr/bin/c", "ccc")
    }
    val fractions = mutableListOf<Float>()

    extractor.extract({ archive.inputStream() }, tempFolder.newFolder("rootfs")) { fractions += it }

    assertTrue("expected at least one progress emission", fractions.isNotEmpty())
    assertTrue("fractions out of [0,1]: $fractions", fractions.all { it in 0f..1f })
    assertEquals("fractions must not decrease", fractions.sorted(), fractions)
  }

  /** A stream that cannot say its own length still extracts; it just has nothing to divide by. */
  @Test
  fun extract_reportsNoFractionWhenTheArchiveLengthIsUnknown() = runTest {
    val archive = tarZst { file("usr/bin/a", "aaa") }
    val lengthless: ArchiveSource = ArchiveSource {
      object : InputStream() {
        private val delegate = ByteArrayInputStream(archive)
        override fun read(): Int = delegate.read()
        override fun read(b: ByteArray, off: Int, len: Int): Int = delegate.read(b, off, len)
        override fun available(): Int = 0
      }
    }
    val fractions = mutableListOf<Float>()
    val target = tempFolder.newFolder("rootfs")

    extractor.extract(lengthless, target) { fractions += it }

    assertEquals("aaa", File(target, "usr/bin/a").readText())
    assertTrue("expected no emissions, got $fractions", fractions.isEmpty())
  }

  /**
   * Writing, not decoding, is most of an install on the device, so the two overlap: while an
   * entry is still being written, the decoder reads on. Holding the first entry's progress -
   * reported once that entry is on disk - must not hold the archive's reading back.
   */
  @Test
  fun extract_decodesAheadWhileAnEarlierEntryIsStillBeingWritten() = runTest {
    val archive = incompressibleBlobs()
    val source = ReadToTheEndSource(archive)
    val readsWhileHeld = mutableListOf<Boolean>()

    extractor.extract(source, tempFolder.newFolder("rootfs")) {
      recordFirstReadAhead(readsWhileHeld, source)
    }

    assertEquals("the archive was not read past the held entry", listOf(true), readsWhileHeld)
  }

  /** Whether the held entry was read past, recorded only on the first callback the extract makes. */
  private suspend fun recordFirstReadAhead(seen: MutableList<Boolean>, source: ReadToTheEndSource) {
    if (seen.isNotEmpty()) return
    seen += withTimeoutOrNull(5.seconds) { source.readToTheEnd.await() } != null
  }

  /** An archive of three incompressible entries, so decoding and writing overlap. */
  private fun incompressibleBlobs(): ByteArray = tarZst {
    repeat(3) { file("blob/$it", Random(it).nextBytes(INCOMPRESSIBLE_ENTRY_BYTES)) }
  }

  /** An archive that says when its last byte has been read, so a test can tell how far decoding got. */
  private class ReadToTheEndSource(private val archive: ByteArray) : ArchiveSource {
    val readToTheEnd = CompletableDeferred<Unit>()

    override fun open(): InputStream = object : ByteArrayInputStream(archive) {
      override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also {
        if (pos == count) readToTheEnd.complete(Unit)
      }
    }
  }

  /** [count] files under a directory each, so a hash partition spreads them over every writer. */
  private fun TarZstBuilder.splitTree(count: Int) {
    repeat(count) { index -> file("usr/lib/pkg$index/file$index", "content $index") }
  }

  private companion object {
    /** Random, so zstd cannot shrink the archive into the one piece of it the decoder reads first. */
    const val INCOMPRESSIBLE_ENTRY_BYTES = 256 * 1024

    /** Two of the writers' own 1 MiB chunks, so the source is certainly still in flight beside its link. */
    const val IN_FLIGHT_ENTRY_BYTES = 2 * 1024 * 1024

    const val IN_FLIGHT_SEED = 7

    /** More entries than a writer can take in one go, so more than one of them writes. */
    const val SPLIT_ENTRIES = 40
  }

  private fun File.isSymlink(): Boolean = Files.isSymbolicLink(toPath())
}
