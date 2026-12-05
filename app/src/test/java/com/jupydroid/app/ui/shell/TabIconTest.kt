package com.jupydroid.app.ui.shell

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Star
import androidx.navigation3.runtime.NavKey
import com.jupydroid.app.Console
import com.jupydroid.app.ContributedDocument
import com.jupydroid.app.Editor
import com.jupydroid.app.Explorer
import com.jupydroid.app.SpacesHome
import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.extension.api.DocumentContribution
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * `tabIcon`'s rows, and the one it falls back to.
 *
 * `NavKey` is navigation3's open interface, so a key the strip does not name - the Spaces home and
 * the browser are the two the shell can reach - wears the plain file glyph rather than nothing.
 */
class TabIconTest {
  private val chat = DocumentContribution(id = "ai.chat", suffix = ".chat", icon = Icons.Filled.Star) { _, _ -> }

  @Test
  fun aDocumentKeyWearsItsKindGlyph() {
    assertEquals(Icons.AutoMirrored.Filled.MenuBook, tabIcon(Editor("notes/a.ipynb"), emptyList()))
  }

  @Test
  fun aConsoleKeyWearsTheCodeGlyph() {
    assertEquals(Icons.Filled.Code, tabIcon(Console("console-1"), emptyList()))
  }

  @Test
  fun aKeyTheStripDoesNotNameWearsThePlainFileGlyph() {
    val unnamed: List<NavKey> = listOf(SpacesHome, Explorer(BASE_SPACE.id))

    unnamed.forEach { key -> assertEquals(Icons.AutoMirrored.Filled.InsertDriveFile, tabIcon(key, emptyList())) }
  }

  @Test
  fun aContributedDocumentWearsItsContributionsGlyph() {
    assertEquals(Icons.Filled.Star, tabIcon(ContributedDocument("ai.chat", "a.chat"), listOf(chat)))
  }
}
