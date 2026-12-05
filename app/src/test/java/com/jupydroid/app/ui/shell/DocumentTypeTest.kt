package com.jupydroid.app.ui.shell

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The document kind a tab's reload control reports - jupyterlab's `fileType` `displayName` reduced
 * to the one distinction this app has, since `.ipynb` is the only editor it switches on.
 */
class DocumentTypeTest {
  @Test
  fun aNotebookSuffixIsANotebook() {
    assertEquals("Notebook", documentTypeOf("notes/Report.ipynb"))
  }

  @Test
  fun everyOtherPathIsAFile() {
    assertEquals("File", documentTypeOf("scripts/train.py"))
    assertEquals("File", documentTypeOf("README"))
  }
}
