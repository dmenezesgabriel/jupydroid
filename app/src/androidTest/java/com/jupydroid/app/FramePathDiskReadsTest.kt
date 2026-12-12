package com.jupydroid.app

import android.os.StrictMode
import android.os.strictmode.Violation
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor

/**
 * **A launch's frame path reads no file.** The thread that draws a launch builds the container and
 * composes the first screen, and neither may wait on the disk: every read there is a frame the
 * person sees as missing (ADR-0234).
 *
 * This is the check that keeps the launch clean after the fact. `JupydroidApplication`'s own
 * `reportDiskReadsWhenDebuggable` only *logs* a violation, and logcat is evidence a person reads,
 * not a gate; here the policy is armed in the test and a violation fails the run.
 *
 * The container is asked for on the frame thread exactly as `MainActivity.onCreate`'s `setContent`
 * asks for it, and the activity is launched after it: the container is built once per process, so a
 * run that follows another test in the same process still checks the composition.
 *
 * ```
 * ANDROID_SERIAL=<serial> scripts/instrumented-suite-driver.sh com.jupydroid.app.FramePathDiskReadsTest
 * ```
 *
 * A read the platform makes while answering `getFilesDir` - `ContextImpl`'s own `exists` of the
 * data directory, and `ensurePrivateDirExists` - is not an app-requested read, and it is the one
 * class this test names as not ours (ADR-0234).
 */
@RunWith(AndroidJUnit4::class)
class FramePathDiskReadsTest {
  @Test
  fun launchingTheAppReadsNoFileTheAppAsksForOnTheFrameThread() {
    val violations = CopyOnWriteArrayList<Violation>()
    val previous = armDiskReadPolicyOnTheFrameThread(violations)
    try {
      buildTheContainerAsTheFrameDoes()
      ActivityScenario.launch(MainActivity::class.java).use {
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
      }
    } finally {
      restorePolicyOnTheFrameThread(previous)
    }

    val ours = violations.filter { it.isTheAppsOwnRead() }
    assertTrue(
      "the frame path read ${ours.size} file(s) on the thread that draws:\n" +
        ours.joinToString("\n") { it.traceText() },
      ours.isEmpty(),
    )
  }

  /** The container, asked for on the main thread as `MainActivity.onCreate`'s `setContent` asks. */
  private fun buildTheContainerAsTheFrameDoes() {
    InstrumentationRegistry.getInstrumentation().runOnMainSync {
      ApplicationProvider.getApplicationContext<JupydroidApplication>().container
    }
  }

  /** Arms `detectDiskReads` on the frame thread and answers the policy it replaced. */
  private fun armDiskReadPolicyOnTheFrameThread(violations: MutableList<Violation>): StrictMode.ThreadPolicy {
    var previous = StrictMode.getThreadPolicy()
    val listener = StrictMode.OnThreadViolationListener { violations += it }
    InstrumentationRegistry.getInstrumentation().runOnMainSync {
      previous = StrictMode.getThreadPolicy()
      StrictMode.setThreadPolicy(
        StrictMode.ThreadPolicy.Builder()
          .detectDiskReads()
          .penaltyListener(Executor { it.run() }, listener)
          .build(),
      )
    }
    return previous
  }

  /** A policy armed by a test must not outlive it: the next test in the process inherits this thread. */
  private fun restorePolicyOnTheFrameThread(policy: StrictMode.ThreadPolicy) {
    InstrumentationRegistry.getInstrumentation().runOnMainSync { StrictMode.setThreadPolicy(policy) }
  }

  /**
   * Whether the app's own code asked for this read, as opposed to the platform answering
   * `getFilesDir`: `ContextImpl` stats its data directory the first time it is asked for it
   * (`getDataDir`'s `exists`) and creates it (`ensurePrivateDirExists`), and neither is a read the
   * app asked for (ADR-0234).
   */
  private fun Violation.isTheAppsOwnRead(): Boolean =
    traceText().contains(APP_PACKAGE) && !traceText().contains(PLATFORM_DIRECTORY_LOOKUP)

  /** The violation's kind and its frames, one per line, as a log line would show them. */
  private fun Violation.traceText(): String = "${javaClass.simpleName}\n" + stackTrace.joinToString("\n") { "  at $it" }

  private companion object {
    const val APP_PACKAGE = "com.jupydroid.app."

    /** `Context.getFilesDir`'s own lookups, which every first ask of the directory makes (ADR-0234). */
    const val PLATFORM_DIRECTORY_LOOKUP = "android.app.ContextImpl."
  }
}
