package com.jupydroid.app.ui

import android.graphics.BitmapFactory
import android.os.ParcelFileDescriptor
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The suite's evidence fixture writes the composition it is handed to a PNG, in the app's own
 * storage and in `/sdcard` where the host pulls it from.
 *
 * Instrumented rather than JVM because both halves need a real composition root and a real shell:
 * `captureToImage` draws through the Compose host, and the `/sdcard` copy is made by
 * `UiAutomation.executeShellCommand`. What the run leaves behind is local only.
 */
@RunWith(AndroidJUnit4::class)
class EvidenceScreenshotTest {
  @get:Rule val compose = createComposeRule()

  @Test
  fun theSavedPngIsTheScreenshotAndTheShellHoldsACopyOfIt() {
    compose.setContent { Box(Modifier.size(SIZE)) }

    val file = compose.captureEvidencePng(FILE_NAME)

    val savedBytes = file.length()
    assertTrue("expected a non-empty screenshot at ${file.absolutePath}", savedBytes > 0)
    val bitmap = BitmapFactory.decodeFile(file.absolutePath)
    val side = with(compose.density) { SIZE.toPx() }
    assertEquals("the PNG is the ${SIZE.value}dp box in pixels", side.toInt(), bitmap.width)
    assertEquals(
      "the shell's copy of $FILE_NAME is not the PNG that was saved",
      savedBytes.toString(),
      shellSize(FILE_NAME),
    )
  }

  /** The bytes `/sdcard` holds under [name], as the shell sees them. */
  private fun shellSize(name: String): String {
    val instrumentation = InstrumentationRegistry.getInstrumentation()
    val automation = instrumentation.uiAutomation
    val listing = automation.executeShellCommand("stat -c %s /sdcard/$name")
    val input = ParcelFileDescriptor.AutoCloseInputStream(listing)
    val reader = input.bufferedReader()
    val size = reader.readText()
    return size.trim()
  }

  private companion object {
    const val FILE_NAME = "evidence-screenshot-fixture.png"
    val SIZE = 24.dp
  }
}
