package com.jupydroid.app.ui.console

import com.jupydroid.app.data.fake.FakeEditorSettingsRepository
import com.jupydroid.app.data.fake.FakeWorkspaceRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * The three collaborators a Console screen is built from are one value, so the destination that
 * builds the screen states each once (ADR-0241).
 */
class ConsoleScreenSetupTest {
  private val editorSettings = FakeEditorSettingsRepository()
  private val workspace = FakeWorkspaceRepository()

  @Test
  fun theSameCollaboratorsTwiceAreOneValue() {
    val first = ConsoleScreenSetup(editorSettings, "Analysis.ipynb", workspace)
    val second = ConsoleScreenSetup(editorSettings, "Analysis.ipynb", workspace)

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** Each collaborator is part of the value: a Console on another session is not the same screen. */
  @Test
  fun everyCollaboratorIsInTheOneValue() {
    val base = ConsoleScreenSetup(editorSettings, "Analysis.ipynb", workspace)

    assertNotEquals(base, ConsoleScreenSetup(FakeEditorSettingsRepository(), "Analysis.ipynb", workspace))
    assertNotEquals(base, ConsoleScreenSetup(editorSettings, "Other.ipynb", workspace))
    assertNotEquals(base, ConsoleScreenSetup(editorSettings, "Analysis.ipynb", FakeWorkspaceRepository()))
  }
}
