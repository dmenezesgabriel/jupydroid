package com.jupydroid.app.ui.spaces

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.jupydroid.app.data.disk.DiskSpaceRepository
import com.jupydroid.app.data.space.SpaceAbi
import com.jupydroid.app.data.space.baseSpaceDir
import com.jupydroid.app.data.space.baseSpaceInstaller
import com.jupydroid.app.data.space.spaceImageInstaller
import com.jupydroid.app.data.space.spaceShell
import com.jupydroid.app.data.space.spacesDir
import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.port.SpaceShellEvent
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.time.Duration.Companion.minutes

/**
 * **[`pendingRestoreScript`] read through the Space's own shell**: a name per marked line, nothing
 * for a Space with no pending record - measured rather than assumed, because the path, the `read`
 * and the marker are all things a shell on this platform has to get right
 * (`app/src/main/java/com/jupydroid/app/ui/spaces/PendingRestoreViewModel.kt`).
 *
 * The Space's record is put back as it was found: it is the user's, and a leftover fixture would
 * make the next start try to re-add a package nobody asked for.
 *
 * ```
 * ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest
 * ANDROID_SERIAL=<serial> scripts/instrumented-suite-driver.sh \
 *   com.jupydroid.app.ui.spaces.PendingRestoreScriptDeviceTest
 * ```
 */
@RunWith(AndroidJUnit4::class)
class PendingRestoreScriptDeviceTest {
  private val instrumentation = InstrumentationRegistry.getInstrumentation()
  private val context = instrumentation.targetContext

  /** The Space's record as it stood before this test, restored by [putTheRecordBack]. */
  private var recordBefore: String? = null

  private val recordFile: File by lazy { File(baseSpaceDir(context), RECORD_PATH) }

  private val shell by lazy {
    spaceShell(context, DiskSpaceRepository(spacesDir(context), spaceImageInstaller(context)))
      ?: error("spaceShell is null on arm64")
  }

  @Before
  fun onlyWhereASpaceCanRun() {
    assumeTrue(
      "no rootfs ships for ${Build.SUPPORTED_ABIS.first()}, so there is no Space to run",
      runCatching { SpaceAbi.of(Build.SUPPORTED_ABIS.first()) }.isSuccess,
    )
    runBlocking { baseSpaceInstaller(context).installIfNeeded() }
    val existing = recordFile.takeIf { it.isFile }
    recordBefore = existing?.readText()
  }

  @After
  fun putTheRecordBack() {
    val before = recordBefore
    if (before == null) {
      recordFile.delete()
      return
    }
    recordFile.writeText(before)
  }

  /** The record's names come back one per line, marked, in the order the record holds them. */
  @Test(timeout = 300_000)
  fun theScriptPrintsTheRecordsNamesMarked() {
    recordFile.writeText("gcc\njq\nnodejs\n")
    assertEquals(listOf("pending-restore:gcc", "pending-restore:jq", "pending-restore:nodejs"), printed())
  }

  /** Nothing pending is nothing printed: an absent record is not an error and not a name. */
  @Test(timeout = 300_000)
  fun anAbsentRecordPrintsNothing() {
    recordFile.delete()
    assertEquals(emptyList<String>(), printed())
  }

  /** What one run of the script printed, its terminal event dropped. */
  private fun printed(): List<String> {
    val script = pendingRestoreScript()
    val run = shell.run(BASE_SPACE.id, script, READ_BOUND)
    val events = runBlocking { run.toList() }
    val outputs = events.filterIsInstance<SpaceShellEvent.Output>()
    return outputs.map { it.line }
  }

  private companion object {
    /**
     * `ApkWorldRecord`'s record, under the Space's own state
     * (`app/src/main/java/com/jupydroid/app/data/space/ApkWorldRecord.kt`).
     */
    const val RECORD_PATH = ".jupydroid/apk-restore-pending"

    val READ_BOUND = 1.minutes
  }
}
