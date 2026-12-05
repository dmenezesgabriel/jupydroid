package com.jupydroid.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.onRoot
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import java.io.File
import java.io.FileOutputStream

/**
 * Captures what [this] rule hosts as a PNG and returns the app's own copy of it.
 *
 * The image is written twice for one reason: the app-private file proves the capture, and
 * `/sdcard` holds the copy `adb pull` reads after the run - written as the shell user through
 * `UiAutomation.executeShellCommand`, because the app's own storage does not survive the
 * uninstall a `connected*` task performs.
 *
 * ```
 * compose.captureEvidencePng("console-transcript.png")
 * ```
 */
internal fun ComposeContentTestRule.captureEvidencePng(fileName: String): File {
  val capture = onRoot().captureToImage()
  val bitmap = capture.asAndroidBitmap()
  val context = ApplicationProvider.getApplicationContext<Context>()
  val file = File(context.getExternalFilesDir(null), fileName)
  writePng(bitmap, file)
  assertTrue("expected a non-empty screenshot at ${file.absolutePath}", file.length() > 0)
  copyToSdCard(file, fileName)
  return file
}

private fun writePng(bitmap: Bitmap, file: File) {
  val stream = FileOutputStream(file)
  stream.use { bitmap.compress(Bitmap.CompressFormat.PNG, PNG_QUALITY, it) }
}

private fun copyToSdCard(file: File, fileName: String) {
  val automation = InstrumentationRegistry.getInstrumentation().uiAutomation
  val copied = automation.executeShellCommand("cp ${file.absolutePath} /sdcard/$fileName")
  copied.use { drain(it) }
}

/** The copy's own `cp` writes nothing back, but the pipe has to be read for it to finish. */
private fun drain(descriptor: ParcelFileDescriptor) {
  val input = ParcelFileDescriptor.AutoCloseInputStream(descriptor)
  input.use { it.readBytes() }
}

private const val PNG_QUALITY = 100
