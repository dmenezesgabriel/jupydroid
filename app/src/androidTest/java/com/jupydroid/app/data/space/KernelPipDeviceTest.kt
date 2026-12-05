package com.jupydroid.app.data.space

import android.os.Build
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * **A terminal installs a package for the kernel its notebooks run on** - `jupydroid-env pip`
 * runs the default kernelspec's own interpreter with `-m pip` under that spec's environment, so
 * the wheel lands in the glibc user base the kernel imports from and nowhere the musl interpreter
 * reads (ADR-0166 split the two bases; nothing in the terminal named the kernel's pip before this).
 *
 * The terminal's route by name, through [runInSpace] - the app's own process, under the same
 * seccomp filter a terminal's process gets - and the assertion is `pip show`'s own `Location`, so
 * the reading is the interpreter's answer rather than a path the helper promised.
 *
 * ```
 * ANDROID_SERIAL=TABLET_SERIAL ./gradlew :app:connectedDebugAndroidTest \
 *   -Pandroid.testInstrumentationRunnerArguments.class=com.jupydroid.app.data.space.KernelPipDeviceTest
 * ```
 *
 * TABLET ONLY (SM-X216B): only arm64 ships a rootfs and a gnu payload. Needs the tablet online -
 * the install downloads from PyPI.
 */
@RunWith(AndroidJUnit4::class)
class KernelPipDeviceTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val dirs by lazy { SpaceDirs(baseSpaceDir(context)) }

  @Before
  fun onlyWhereASpaceCanRun() {
    assumeTrue(
      "no rootfs ships for ${Build.SUPPORTED_ABIS.first()}, so there is no Space to run",
      spaceRunsHere(),
    )
    runBlocking {
      baseSpaceInstaller(context).installIfNeeded()
      // The APK's own script, explicit: `runInSpace` runs no install, and a Space started by an older
      // APK carries that APK's helper - the verb this test is about would simply be missing.
      JupydroidEnvHelper.install(dirs.spaceDir, context.assets::open)
    }
    uninstallProbe()
  }

  /**
   * The cleanup runs only where the test did.
   *
   * JUnit runs `@After` for a test its `@Before` assumption skipped, so the unguarded
   * [uninstallProbe] called [runInSpace] on a device with no rootfs for its own abi and every skip
   * became a failure: `Cannot run program .../lib/x86_64/libproot.so` on `dev36`, where this class
   * must skip rather than pass (a fake gateway would echo the install).
   */
  @After
  fun removeWhatTheProbeInstalled() {
    if (spaceRunsHere()) uninstallProbe()
  }

  /** Whether a Space's rootfs ships for this device's abi - the one condition [onlyWhereASpaceCanRun] assumes. */
  private fun spaceRunsHere(): Boolean = runCatching { SpaceAbi.of(Build.SUPPORTED_ABIS.first()) }.isSuccess

  /**
   * The install lands where the kernel reads: `pip show` answers from the glibc user base, the
   * distribution is on disk there, and the musl base the terminal's own `pip` writes to holds none
   * of it.
   */
  @Test(timeout = 900_000)
  fun theTerminalInstallsForTheSpacesKernel() {
    val install = runInSpace(SPACE_SHELL, "-c", "jupydroid-env pip install $PROBE_PACKAGE")
    Log.i(SPACE_LOG_TAG, "jupydroid-env pip install: exit=${install.exitCode} ${install.output}")

    val show = runInSpace(SPACE_SHELL, "-c", "jupydroid-env pip show $PROBE_PACKAGE")
    Log.i(SPACE_LOG_TAG, "jupydroid-env pip show: exit=${show.exitCode} ${show.output}")

    assertTheKernelReportsIt(show.output)
    assertTheMuslBaseHasNone()
  }

  /** `pip show`'s own `Location` is the interpreter's answer, and the base is on disk too. */
  private fun assertTheKernelReportsIt(said: String) {
    assertTrue(
      "the kernel's pip did not report the package from its own user base: $said",
      said.contains("Location: /$SPACE_GNU_PKGS_DIR/lib/python3.12/site-packages"),
    )
    val kernelBase = entriesIn(dirs.gnuPkgs)
    assertTrue(
      "no $PROBE_PACKAGE under the kernel's user base: $kernelBase",
      kernelBase.any { it.startsWith(PROBE_PACKAGE) },
    )
  }

  /** The musl base is the terminal's own pip's, and the kernel's install must not reach it. */
  private fun assertTheMuslBaseHasNone() {
    val muslBase = entriesIn(dirs.pkgs)
    assertFalse(
      "the install reached the musl user base: $muslBase",
      muslBase.any { it.startsWith(PROBE_PACKAGE) },
    )
  }

  /**
   * The kernel is the Space's *setting*, not a fixed name: the verb follows
   * `JUPYDROID_DEFAULT_KERNEL`, and a name no kernelspec holds is refused with the name in the
   * message rather than silently installing for `python3`.
   */
  @Test(timeout = 120_000)
  fun anUnknownDefaultKernelIsRefusedByName() {
    val run = runInSpace(
      SPACE_SHELL,
      "-c",
      "jupydroid-env pip install $PROBE_PACKAGE",
      extraEnv = mapOf("JUPYDROID_DEFAULT_KERNEL" to "no-such-kernel"),
    )
    Log.i(SPACE_LOG_TAG, "jupydroid-env pip with no such kernel: exit=${run.exitCode} ${run.output}")

    assertEquals(1, run.exitCode)
    assertTrue(
      "the refusal must name the kernel it could not find: ${run.output}",
      "no-such-kernel" in run.output,
    )
  }

  /**
   * The other side of the split, pinned: bare `pip` is the musl interpreter's (ADR-0192), so its
   * install lands in `pkgs/` and the kernel's pip — asked through the same verb — reports no such
   * package. A change that repointed bare `pip` at the kernel would fail here, which is the point:
   * the uv flow reads `/pkgs/bin/uv` from it.
   */
  @Test(timeout = 900_000)
  fun theTerminalsOwnPipInstallsIntoTheMuslUserBase() {
    val install = runInSpace(SPACE_SHELL, "-c", "pip install $PROBE_PACKAGE")
    Log.i(SPACE_LOG_TAG, "bare pip install: exit=${install.exitCode} ${install.output}")

    val kernel = runInSpace(SPACE_SHELL, "-c", "jupydroid-env pip show $PROBE_PACKAGE")
    Log.i(SPACE_LOG_TAG, "jupydroid-env pip show after the musl install: ${kernel.output}")

    val muslBase = entriesIn(dirs.pkgs)
    assertTrue(
      "bare pip installed nothing into the musl user base: $muslBase",
      muslBase.any { it.startsWith(PROBE_PACKAGE) },
    )
    val said = kernel.output
    assertFalse(
      "the kernel's pip saw the musl base's package: $said",
      "Name: $PROBE_PACKAGE" in said,
    )
  }

  /** The entries one user base holds, read off the host - the Space's own site-packages. */
  private fun entriesIn(userBase: File): List<String> {
    val entries = File(userBase, SITE_PACKAGES).list() ?: return emptyList()
    return entries.toList()
  }

  /**
   * Each run starts from no probe package in either user base, and leaves none: "Requirement
   * already satisfied" would pass this test without an install having landed anywhere.
   */
  private fun uninstallProbe() {
    val kernel = runInSpace(SPACE_SHELL, "-c", "jupydroid-env pip uninstall -y $PROBE_PACKAGE")
    Log.i(SPACE_LOG_TAG, "jupydroid-env pip uninstall (best effort): exit=${kernel.exitCode}")
    val musl = runInSpace(SPACE_SHELL, "-c", "pip uninstall -y $PROBE_PACKAGE")
    Log.i(SPACE_LOG_TAG, "bare pip uninstall (best effort): exit=${musl.exitCode}")
  }

  private companion object {
    /** Small, pure-Python, wheel-published - and deliberately absent from `requirements-gnu.lock`. */
    const val PROBE_PACKAGE = "tabulate"

    const val SITE_PACKAGES = "lib/python3.12/site-packages"
  }
}
