package com.jupydroid.app.ui.shell

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Code
import com.jupydroid.app.domain.port.KernelSessionModel
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The icon a Sessions and Tabs row wears by `Session.IModel.type` - `consoleIcon`, `notebookIcon`
 * and `jupyterIcon` in the reference, in the app's own glyph set.
 */
class SessionIconTest {
  private fun sessionOf(type: String) =
    KernelSessionModel("session-1", "kernel-1", "python3", "a.ipynb", "a.ipynb", type)

  @Test
  fun aNotebookSessionWearsTheNotebookGlyph() {
    assertEquals(Icons.AutoMirrored.Filled.MenuBook, sessionIcon(sessionOf("notebook")))
  }

  @Test
  fun aConsoleSessionWearsTheCodeGlyph() {
    assertEquals(Icons.Filled.Code, sessionIcon(sessionOf("console")))
  }

  /** `"file"` is the third kind the model names, and a kind it does not is drawn the same way. */
  @Test
  fun aFileOrUnknownKindWearsThePlainFileGlyph() {
    assertEquals(Icons.AutoMirrored.Filled.InsertDriveFile, sessionIcon(sessionOf("file")))
    assertEquals(Icons.AutoMirrored.Filled.InsertDriveFile, sessionIcon(sessionOf("terminal")))
  }
}
