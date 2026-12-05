package com.jupydroid.app.data.space

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File

/**
 * The two ends of the bridge that only a device can answer: the inotify watch hears a script
 * landing in `pkgs-gnu/bin` (what a `%pip` under proot does), and the wrapper it writes execs the
 * script under the glibc kernel env - `runInSpace` runs inside the app process, under the same
 * seccomp filter a terminal's process gets.
 *
 * Instrumented rather than JVM because `android.os.FileObserver` is the platform's inotify, and a
 * JVM test would be testing a stub of it - the `InotifyWorkspaceWatcherTest` reason.
 *
 * TABLET ONLY (SM-X216B): the exec half runs a process inside the Space's root, which only the
 * arm64 image provides.
 */
@RunWith(AndroidJUnit4::class)
class GnuConsoleScriptBridgeDeviceTest {
  @get:Rule val spaceDir = TemporaryFolder()
  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val baseDir by lazy { baseSpaceDir(context) }
  private val baseDirs by lazy { SpaceDirs(baseDir) }

  @Before
  fun onlyWhereASpaceCanRun() {
    assumeTrue(
      "no rootfs ships for ${Build.SUPPORTED_ABIS.first()}, so there is no Space to run",
      runCatching { SpaceAbi.of(Build.SUPPORTED_ABIS.first()) }.isSuccess,
    )
    runBlocking { baseSpaceInstaller(context).installIfNeeded() }
  }

  @After
  fun removeWhatTheProbeLeft() {
    File(baseDirs.gnuPkgs, "bin/$PROBE_SCRIPT").delete()
    File(baseDirs.gnuBin, PROBE_SCRIPT).delete()
  }

  /** A script written after the watch landed is mirrored without a resync being asked for. */
  @Test
  fun aScriptWrittenWhileWatchingGetsMirrored() = runBlocking {
    val dirs = SpaceDirs(spaceDir.root)
    val bridge = GnuConsoleScriptBridge(dirs)
    bridge.sync()
    coroutineScope {
      val watch = bridge.watchIn(this)
      delay(WATCH_ADDED_MILLIS)
      File(File(dirs.gnuPkgs, "bin"), PROBE_SCRIPT).writeText("#!/bin/sh\necho probe\n")

      awaitMirroredScript(dirs)
      watch.cancelAndJoin()
    }
    assertTrue(File(dirs.gnuBin, PROBE_SCRIPT).isFile)
  }

  /** Wait for the watched script to reach the Space's `gnu-bin`, or fail at the timeout. */
  private suspend fun awaitMirroredScript(dirs: SpaceDirs) {
    withTimeout(SYNC_WITHIN_MILLIS) { while (!File(dirs.gnuBin, PROBE_SCRIPT).isFile) delay(POLL_MILLIS) }
  }

  /**
   * The terminal's half of the claim, on the real base Space: a fresh script in `pkgs-gnu/bin`
   * resolves *by name* through `/gnu-bin` on the Space's PATH, and runs under the glibc kernel
   * env - glibc's user base, the tracer's ENOSYS flag, no musl preload.
   */
  @Test(timeout = 120_000)
  fun theWrapperResolvesByNameAndRunsUnderTheGnuKernelEnv() = runBlocking {
    File(File(baseDirs.gnuPkgs, "bin"), PROBE_SCRIPT).apply {
      parentFile!!.mkdirs()
      writeText("#!/bin/sh\necho U=\$PYTHONUSERBASE S=\$PROOT_SIGSYS_ENOSYS L=\"\$LD_PRELOAD\" P=\$PATH\n")
      setExecutable(true)
    }
    GnuConsoleScriptBridge(baseDirs).sync()

    val run = runInSpace(SPACE_SHELL, "-c", PROBE_SCRIPT)

    assertEquals(0, run.exitCode)
    val seen = run.output.trim()
    assertTrue("expected the gnu env, got: $seen", seen.startsWith("U=/pkgs-gnu S=1 L="))
    assertTrue("expected the gnu bin first on PATH, got: $seen", seen.contains("P=/pkgs-gnu/bin:/pkgs/bin:"))
  }

  private companion object {
    const val PROBE_SCRIPT = "bridge-probe.sh"
    const val WATCH_ADDED_MILLIS = 300L
    const val POLL_MILLIS = 50L
    const val SYNC_WITHIN_MILLIS = 5_000L
  }
}
