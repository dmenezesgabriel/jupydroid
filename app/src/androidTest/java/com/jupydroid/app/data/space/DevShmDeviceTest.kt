package com.jupydroid.app.data.space

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.jupydroid.app.domain.model.BASE_SPACE
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * **POSIX shm and named semaphores through the bound `/dev/shm`**, asked of the Space's musl
 * `python3` - the interpreter the terminal itself runs ([ProotCommand] binds the Space's own
 * `dev-shm` over the guest's `/dev/shm`, which Android's `/dev` does not carry).
 *
 * `shm_open` is a plain open and works on the bound dir alone; `sem_open` additionally needs
 * `link()` to publish the semaphore's name, and Android's app-domain policy refuses `link()`
 * anywhere - so `libshm_sem_shim.so` interposes `sem_open` itself (each libc calls its own
 * `link()` directly, not through the PLT, so interposing `link()` cannot reach it) and
 * publishes with `renameat2(NOREPLACE)` (tools/rootfs/shm_sem_shim.c,
 * tools/rootfs/gnu/shm_sem_shim.c). `Lock()` is `sem_open` and `SharedMemory` is `shm_open` +
 * `mmap`: together they are `multiprocessing`'s POSIX half - asked of the musl interpreter
 * the terminal runs and of the glibc one the kernels run.
 *
 * In the app process, where the seccomp filter applies - see [SpaceProcessRun].
 *
 * ```
 * ANDROID_SERIAL=TABLET_SERIAL ./gradlew :app:connectedDebugAndroidTest \
 *   -Pandroid.testInstrumentationRunnerArguments.class=com.jupydroid.app.data.space.DevShmDeviceTest
 * ```
 */
@RunWith(AndroidJUnit4::class)
class DevShmDeviceTest {
  @Before
  fun onlyWhereASpaceCanRun() {
    assumeTrue(
      "no rootfs ships for ${Build.SUPPORTED_ABIS.first()}, so there is no Space to run",
      runCatching { SpaceAbi.of(Build.SUPPORTED_ABIS.first()) }.isSuccess,
    )
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    runBlocking {
      baseSpaceInstaller(context).installIfNeeded()
      gnuSpaceImageInstaller(context).ensureInstalled(spaceDirIn(spacesDir(context), BASE_SPACE.id))
    }
  }

  /**
   * The glibc interpreter's `sem_open` under the kernel env: `libshm_sem_shim.so` answers the
   * publish `link()` denial (measured: glibc `shm_open` already worked over the bound dir,
   * `sem_open` alone returned EACCES). The env is the one the kernelspec writes, resolved for
   * the space the test's interpreter lives in.
   */
  @Test
  fun theGnuInterpreterOpensNamedSemaphoresThroughThePreload() {
    val context = InstrumentationRegistry.getInstrumentation().targetContext
    val run = runInSpace(
      GNU_INTERPRETER,
      "-c",
      LOCK_PROBE,
      extraEnv = SpaceKernelSpec.gnuKernelEnv(spaceDirIn(spacesDir(context), BASE_SPACE.id)),
    )

    assertSurvived(run)
    assertTrue("expected 'lock ok', got: ${run.output}", "lock ok" in run.output)
  }

  /** `sem_open` under the bound dir: a named semaphore is created, taken and given back. */
  @Test
  fun aNamedSemaphoreWorksThroughTheBoundShm() {
    val run = runInSpace(SPACE_INTERPRETER, "-c", LOCK_PROBE)

    assertSurvived(run)
    assertTrue("expected 'lock ok', got: ${run.output}", "lock ok" in run.output)
  }

  /** `shm_open` under the bound dir: the segment is a file `/dev/shm` lists while it lives. */
  @Test
  fun sharedMemoryLandsAsAFileUnderDevShm() {
    val run = runInSpace(SPACE_INTERPRETER, "-c", SHM_PROBE)

    assertSurvived(run)
    assertTrue("expected 'shm ok', got: ${run.output}", "shm ok" in run.output)
    assertTrue("no psm_* file listed under /dev/shm: ${run.output}", "psm_" in run.output)
  }

  private fun assertSurvived(run: SpaceProcessRun) {
    assertEquals("${run.command} exited ${run.exitCode}; output: ${run.output}", 0, run.exitCode)
  }

  private companion object {
    /** `multiprocessing.Lock()` is a `sem_open`'d named semaphore on POSIX. */
    val LOCK_PROBE = """
      import multiprocessing as m
      lock = m.Lock(); lock.acquire(); lock.release(); print("lock ok")
    """.trimIndent().lines().joinToString("; ") {
      it.trim()
    }

    /**
     * `SharedMemory(create=True)` is `shm_open` + `ftruncate` + `mmap`: the file must appear under
     * `/dev/shm` while the segment lives - its `psm_*` name is how POSIX names it.
     */
    val SHM_PROBE = """
      import multiprocessing.shared_memory as s, os
      mem = s.SharedMemory(create=True, size=64)
      mem.buf[:2] = b"ok"
      print("shm ok", bytes(mem.buf[:2]).decode(), os.listdir("/dev/shm"))
      mem.close(); mem.unlink()
    """.trimIndent().lines().joinToString("; ") {
      it.trim()
    }
  }
}
