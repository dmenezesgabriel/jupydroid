package com.jupydroid.app.data.disk

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class LinkSafeTreeSizeTest {
  @get:Rule val tempFolder = TemporaryFolder()

  @Test
  fun sumsTheRegularFilesOfEveryDepth() {
    val root = tempFolder.newFolder("root")
    writeBytes(root, "a.txt", 3)
    writeBytes(root, "nested/b.txt", 5)
    writeBytes(root, "nested/deeper/c.txt", 7)

    assertEquals(15L, sizeTreeUnlinkingLinks(root.toPath()))
  }

  /** A link is weighed as nothing and never walked, so a target outside the tree is never read. */
  @Test
  fun doesNotCountOrFollowALink() {
    val outside = tempFolder.newFolder("outside")
    writeBytes(outside, "big.bin", 100)
    val root = tempFolder.newFolder("root")
    writeBytes(root, "own.txt", 4)
    Files.createSymbolicLink(File(root, "out").toPath(), outside.toPath())

    assertEquals(4L, sizeTreeUnlinkingLinks(root.toPath()))
  }

  @Test
  fun anEmptyTreeIsZero() {
    val empty = tempFolder.newFolder("empty")

    assertEquals(0L, sizeTreeUnlinkingLinks(empty.toPath()))
  }

  private fun writeBytes(dir: File, path: String, bytes: Int) {
    val target = File(dir, path)
    val parent = target.parentFile
    parent?.mkdirs()
    target.writeBytes(ByteArray(bytes))
  }
}
