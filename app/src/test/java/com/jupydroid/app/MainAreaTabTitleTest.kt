package com.jupydroid.app

import androidx.navigation3.runtime.NavKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * What each kind of main-area tab calls itself: `title.label` (`packages/docregistry/src/default.ts:618-621`)
 * for a document, and the static noun - or the value the key carries - for every other kind.
 */
class MainAreaTabTitleTest {
  @Test
  fun aDocumentIsNamedByTheBasenameItLivesUnder() {
    assertEquals("notes.ipynb", Editor("notebooks/notes.ipynb").mainAreaTabTitle(emptyMap()))
    assertEquals("notes.py", FileEditor("src/notes.py").mainAreaTabTitle(emptyMap()))
  }

  @Test
  fun aRenamedDocumentIsNamedByItsNewBasename() {
    val renamed = Editor("notebooks/notes.ipynb")
    val live: Map<NavKey, String> = mapOf(renamed to "docs/renamed.ipynb")

    assertEquals("renamed.ipynb", renamed.mainAreaTabTitle(live))
  }

  @Test
  fun aContributedDocumentIsNamedByItsPathBasename() {
    assertEquals("readme.md", ContributedDocument("site", "docs/readme.md").mainAreaTabTitle(emptyMap()))
  }

  @Test
  fun aTerminalCarriesTheSessionNameTheRunningPanelShows() {
    assertEquals("Terminal terminals/1", Terminal("terminals/1").mainAreaTabTitle(emptyMap()))
  }

  @Test
  fun aConsoleCarriesItsOwnTitle() {
    assertEquals("Console 1", Console("notes.ipynb", "Console 1").mainAreaTabTitle(emptyMap()))
  }

  @Test
  fun theKindsWithoutADocumentCarryTheirNouns() {
    assertEquals("Launcher", Launcher.mainAreaTabTitle(emptyMap()))
    assertEquals("Settings", Settings.mainAreaTabTitle(emptyMap()))
    assertEquals("Licences", Licences.mainAreaTabTitle(emptyMap()))
  }

  @Test
  fun aKeyTheStripDoesNotDrawIsRefusedByName() {
    val refusal = assertThrows(IllegalStateException::class.java) {
      Explorer("base").mainAreaTabTitle(emptyMap())
    }

    assertEquals(
      "mainAreaTabTitle: Explorer(spaceId=base) is not a main-area key " +
        "(Editor|FileEditor|ContributedDocument|Terminal|Console|Launcher|Settings|Licences)",
      refusal.message,
    )
  }
}
