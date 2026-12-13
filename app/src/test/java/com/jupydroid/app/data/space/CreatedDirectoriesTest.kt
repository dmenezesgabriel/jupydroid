package com.jupydroid.app.data.space

import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

class CreatedDirectoriesTest {
  @get:Rule val tempFolder = TemporaryFolder()

  @Test
  fun claimAndMake_makesADirectoryThatIsNotThere() {
    val directory = File(tempFolder.newFolder("rootfs"), "usr/bin")
    val made = CreatedDirectories()

    assertTrue(made.claimAndMake(directory))
    assertTrue(directory.isDirectory)
    assertTrue(made.holds(directory))
  }

  @Test
  fun claimAndMake_doesNotCountADirectoryThatWasAlreadyOnDisk() {
    val directory = File(tempFolder.newFolder("rootfs"), "usr/bin").apply { mkdirs() }

    assertFalse(CreatedDirectories().claimAndMake(directory))
  }

  /**
   * The state a writer is in between making a directory and recording it, forced rather than
   * scheduled: the creator lands the directory and then holds, so another writer is free to read
   * the tree at exactly the moment a create-then-record claim is still unrecorded. The count of a
   * directory entry must not change with that order.
   */
  @Test
  fun claimAndMake_countsADirectoryAnotherWriterHasJustMade() {
    val directory = File(tempFolder.newFolder("rootfs"), "usr/bin")
    val creating = CountDownLatch(1)
    val release = CountDownLatch(1)
    val made = CreatedDirectories(DirectoryCreationHeldAfterMaking(creating, release))
    val first = thread(name = "first-writer") { made.claimAndMake(directory) }
    try {
      assertTrue("the first writer never reached its create step", creating.await(5, TimeUnit.SECONDS))
      assertTrue(
        "the directory entry must count while the writer that made it is still held",
        made.claimAndMake(directory),
      )
    } finally {
      release.countDown()
      first.join(5_000)
    }
    assertFalse("the held writer must not still be running", first.isAlive)
  }

  @Test
  fun claimAndMake_namesADirectoryItCannotMake() {
    val root = tempFolder.newFolder("rootfs")
    val blocked = File(root, "usr/bin")
    blocked.parentFile!!.mkdirs()
    blocked.writeText("a file where the archive states a directory")

    val refusal = assertThrows(IllegalStateException::class.java) {
      CreatedDirectories().claimAndMake(blocked)
    }

    val message = requireNotNull(refusal.message)
    assertTrue("the refusal must name '${blocked.path}', was '$message'", message.contains(blocked.path))
  }

  /** A creation step that lands the directory and then holds, the way a preempted writer does. */
  private class DirectoryCreationHeldAfterMaking(
    private val made: CountDownLatch,
    private val release: CountDownLatch,
  ) : (File) -> Unit {
    override fun invoke(directory: File) {
      directory.mkdirs()
      made.countDown()
      release.await()
    }
  }
}
