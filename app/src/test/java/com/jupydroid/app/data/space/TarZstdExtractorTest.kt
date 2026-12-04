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

  private companion object {
    /** Random, so zstd cannot shrink the archive into the one piece of it the decoder reads first. */
    const val INCOMPRESSIBLE_ENTRY_BYTES = 256 * 1024
  }

  private fun File.isSymlink(): Boolean = Files.isSymbolicLink(toPath())
}
