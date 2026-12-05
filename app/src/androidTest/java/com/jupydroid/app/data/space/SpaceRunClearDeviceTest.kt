package com.jupydroid.app.data.space

import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.net.LocalSocketAddress.Namespace
import android.system.Os
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

/**
 * **A start's clear removes every entry type**, on ART where it matters: a killed server leaves
 * regular files *and* the kernels' `kernel-<uuid>-ipc-<n>` Unix sockets behind, and
 * `java.io.File.deleteRecursively()` answers success for a socket or a FIFO while leaving it -
 * `delete()` and `exists()` both answer false for a non-regular entry, so the fold reports the
 * removal that never happened. The JVM test cannot see this: a desktop JVM deletes the socket.
 *
 * The Space is a temporary directory, so nothing here starts a server or touches the installed
 * base Space; what it proves is the directory's contract, which is the half of ADR-0128 the start
 * path depends on.
 *
 * ```
 * ANDROID_SERIAL=<serial> scripts/instrumented-suite-driver.sh \
 *   com.jupydroid.app.data.space.SpaceRunClearDeviceTest
 * ```
 */
@RunWith(AndroidJUnit4::class)
class SpaceRunClearDeviceTest {
  private val spaceDir = File(
    InstrumentationRegistry.getInstrumentation().targetContext.cacheDir,
    "run-clear-${System.nanoTime()}",
  )
  private val dirs = SpaceDirs(spaceDir)

  @Before
  fun provisionSpace() {
    dirs.ensure()
  }

  @After
  fun removeSpace() {
    spaceDir.deleteRecursively()
  }

  @Test
  fun clearRuntime_removesTheSocketsAndPipesAKilledServerLeft() {
    File(dirs.runtime, "jpserver-9-open.html").writeText("stale")
    val nested = File(dirs.runtime, "kernels/k1")
    nested.mkdirs()
    File(nested, "conn.json").writeText("stale")
    UnixSocketFile(File(dirs.runtime, "kernel-abc-ipc-1")).create()
    FifoFile(File(dirs.runtime, "kernel-abc-ipc-2")).create()

    dirs.clearRuntime()

    val runtime = dirs.runtime
    assertEquals("entries left in $runtime", emptyList<String>(), entriesOf(runtime))
    assertTrue("expected $runtime kept, found it gone", runtime.isDirectory)
  }

  @Test
  fun clearRuntime_isANoOperationWhereNothingWasProvisionedYet() {
    val unprovisioned = SpaceDirs(File(spaceDir, "never-provisioned"))

    unprovisioned.clearRuntime()

    val runtime = unprovisioned.runtime
    assertTrue("clearing created $runtime", !runtime.exists())
  }

  private fun entriesOf(directory: File): List<String> {
    val entries = Files.newDirectoryStream(directory.toPath()).use { stream -> stream.map(::nameOf) }
    return entries.sorted()
  }

  private fun nameOf(entry: Path): String {
    val name = entry.fileName
    return name.toString()
  }

  /** A Unix-domain socket as a kernel leaves it: bound under the filesystem namespace, then closed. */
  private class UnixSocketFile(private val file: File) {
    fun create() {
      LocalSocket().use { socket ->
        socket.bind(LocalSocketAddress(file.path, Namespace.FILESYSTEM))
      }
    }
  }

  /** `mkfifo` as the image's own tools would leave one. */
  private class FifoFile(private val file: File) {
    fun create() = Os.mkfifo(file.path, OWNER_READ_WRITE)

    private companion object {
      const val OWNER_READ_WRITE = 0x180
    }
  }
}
