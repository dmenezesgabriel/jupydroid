package com.jupydroid.app.data.space

import android.content.Context
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import org.junit.AfterClass
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.time.Duration.Companion.minutes

/**
 * **The packages an image replacement recorded come back, one `apk add` per name**, through the
 * bounded shell a Space start hands the restore.
 *
 * The record names a package the image does not ship (`jq`) beside one no repository can carry, so
 * one run shows both halves: the real package lands, and only the impossible name stays pending
 * for the next start. `jq` rather than `tree` is deliberate - the image's own busybox ships the
 * `tree` applet at `usr/bin/tree`, so a `tree` probe would pass with no restore at all.
 *
 * In the app process, where seccomp applies ([SpaceProcessRun] says why `run-as` would answer a
 * different question). `Assume`-skipped where no rootfs ships. Needs the tablet online - the same
 * constraint any `apk add` carries.
 *
 * ```
 * ANDROID_SERIAL=<tablet> scripts/instrumented-suite-driver.sh \
 *   com.jupydroid.app.data.space.ApkWorldRestoreDeviceTest
 * ```
 */
@RunWith(AndroidJUnit4::class)
class ApkWorldRestoreDeviceTest {
  @Before
  fun onlyWhereASpaceCanRun() {
    assumeTrue(
      "no rootfs ships for ${Build.SUPPORTED_ABIS.first()}, so there is no Space to run",
      runCatching { SpaceAbi.of(Build.SUPPORTED_ABIS.first()) }.isSuccess,
    )
    check(privateImage) { "apk-restore's image did not land" }
  }

  @Test(timeout = 300_000)
  fun theRecordedPackageReturnsAndOnlyTheImpossibleNameStaysPending() {
    val record = recordPendingPackages()

    restorePendingPackages()

    assertProbePackageRuns()
    val kept = record.readText()
    assertEquals("the record did not keep exactly the name apk could not add", IMPOSSIBLE_PACKAGE, kept.trim())
    assertFalse("the restore reached base's rootfs", File(baseDir, "usr/bin/$PROBE_PACKAGE").isFile)
  }

  /** The record an image replacement leaves, written where the installer writes it. */
  private fun recordPendingPackages(): File {
    val record = File(privateRoot.dir, PENDING_RECORD_PATH)
    val parent = record.parentFile
    parent?.mkdirs()
    record.writeText("$IMPOSSIBLE_PACKAGE\n$PROBE_PACKAGE\n")
    return record
  }

  private fun restorePendingPackages() = runBlocking {
    ApkWorldRestore().restorePending(
      privateRoot.dir,
      run = { script ->
        val request = BoundedShellRequest("apk-restore", script, RESTORE_TIMEOUT)
        boundedShellOutcome(runtime, request)
      },
      log = LogcatSpaceLifecycleLog,
    )
  }

  private fun assertProbePackageRuns() {
    val version = runInSpace(SPACE_SHELL, "-c", "$PROBE_PACKAGE --version", runtime = runtime)
    val printed = version.output
    assertEquals("the restored package did not run: ${printed.take(OUTPUT_EXCERPT)}", 0, version.exitCode)
    val versionLine = printed.trim()
    assertTrue("$PROBE_PACKAGE --version printed $printed", versionLine.startsWith("jq-"))
  }

  private companion object {
    const val OUTPUT_EXCERPT = 400

    /** Absent from the image (`ApkInstallDeviceTest` measures it) and small to fetch. */
    const val PROBE_PACKAGE = "jq"

    /** Outside every repository, so this name can only ever stay pending. */
    const val IMPOSSIBLE_PACKAGE = "apk-restore-probe-not-a-package"

    /** The record `BaseSpaceInstaller` writes; a device test states where it is, not how it parses. */
    const val PENDING_RECORD_PATH = ".jupydroid/apk-restore-pending"

    /** Generous for two `apk add`s over a tablet's network; the start's own bound is the same. */
    val RESTORE_TIMEOUT = 5.minutes

    val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext
    val baseDir: File get() = baseSpaceDir(context)

    /** A Space this test owns: `apk add` mutates its rootfs, which no other suite should read. */
    val privateRoot by lazy { PrivateRootUnderTest(context, "apk-restore-probe") }

    /** The same environment a process in that Space gets in the app: proot plus its DNS source. */
    val runtime: SpaceRuntime by lazy {
      SpaceDirs(privateRoot.dir).ensure()
      SpaceRuntime(privateRoot.dir, File(privateRoot.nativeDir), androidDnsServerSource(context))
    }

    /** The image, extracted once for the class - 407 MB, so not per method. */
    val privateImage: Boolean by lazy {
      privateRoot.extract()
      true
    }

    @JvmStatic
    @AfterClass
    fun removeThePrivateRoot() {
      privateRoot.delete()
    }
  }
}
