package com.jupydroid.app.data.disk

import com.jupydroid.app.domain.port.SpaceSizes
import com.jupydroid.app.domain.port.SpaceSizesContract
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

/** [SpaceSizesContract] against a spaces directory on disk, and the walk behind it. */
class DiskSpaceSizesTest : SpaceSizesContract() {
  @get:Rule val tempFolder = TemporaryFolder()

  private val spaceDir: File get() = File(tempFolder.root, EMPTY_SPACE_ID)

  override fun sizesHolding(bytes: Long): SpaceSizes {
    spaceDir.mkdirs()
    if (bytes > 0) writeBytes(spaceDir, "home/jupydroid/notebook.ipynb", bytes)
    return DiskSpaceSizes(tempFolder.root)
  }

  /** The image, the workspace and the scratch are one tree, so every depth is the Space's weight. */
  @Test
  fun bytesOf_sumsTheFilesOfEveryDepth() = runTest {
    writeBytes(spaceDir, "usr/lib/python3.12/os.py", 30)
    writeBytes(spaceDir, "home/jupydroid/project/.venv/bin/python", 500)
    writeBytes(spaceDir, "tmp/ipykernel_1234/scratch", 7)

    assertEquals(537L, DiskSpaceSizes(tempFolder.root).bytesOf(EMPTY_SPACE_ID))
  }

  @Test
  fun bytesOf_doesNotCountALinkNorTheTargetItPointsAt() = runTest {
    val outside = tempFolder.newFolder("outside")
    writeBytes(outside, "big.bin", 10_000)
    writeBytes(spaceDir, "usr/lib/python3.12/os.py", 30)
    Files.createSymbolicLink(File(spaceDir, "usr/lib/target").toPath(), outside.toPath())

    assertEquals(30L, DiskSpaceSizes(tempFolder.root).bytesOf(EMPTY_SPACE_ID))
  }

  @Test
  fun bytesOf_refusesASpaceThatIsNotThereNamingItsPath() = runTest {
    val missing = File(tempFolder.root, "space-404")

    val refusal = runCatching { DiskSpaceSizes(tempFolder.root).bytesOf("space-404") }.exceptionOrNull()

    assertTrue("expected IllegalArgumentException, was $refusal", refusal is IllegalArgumentException)
    val message = refusal?.message
    assertTrue(
      "message must name '${missing.path}', was '$message'",
      message != null && message.contains(missing.path),
    )
  }

  private fun writeBytes(dir: File, path: String, bytes: Long) {
    val target = File(dir, path)
    val parent = target.parentFile
    parent?.mkdirs()
    target.writeBytes(ByteArray(bytes.toInt()))
  }
}
