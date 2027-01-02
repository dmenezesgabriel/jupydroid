package com.jupydroid.app

import com.jupydroid.app.data.fake.FakeNotebookRepository
import com.jupydroid.app.di.AppContainer
import com.jupydroid.app.di.EnteredSpacePorts
import com.jupydroid.app.di.EnteredWorkspacePorts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * The shell's readings are one value, so the pane composes from the same value on every
 * recomposition of its parent (ADR-0241). The collaborators are built once per test class: a fresh
 * fake per call would make two equal setups unequal, which is a defect in the test and not in the
 * setup.
 */
class ShellSidePaneSetupTest {
  private val container = AppContainer()
  private val ports = EnteredSpacePorts(
    workspace = EnteredWorkspacePorts(
      notebookRepository = FakeNotebookRepository(),
    ),
  )
  private val outline = OpenDocumentOutline()
  private val debugStack = OpenDebugStack()
  private val notebookCells = OpenNotebookCells()
  private val openDocuments = OpenDocuments()

  @Test
  fun theSameReadingsTwiceAreOneValue() {
    val first = setup()
    val second = setup()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** A pane showing another panel is another pane: the shown panel is part of the reading. */
  @Test
  fun aDifferentShownPanelIsADifferentValue() {
    assertNotEquals(setup(), setup(showingPanel = ShownPanel.Shell(SidePanel.DEBUGGER)))
  }

  private fun setup(showingPanel: ShownPanel? = ShownPanel.Shell(SidePanel.FILES)) = ShellSidePaneSetup(
    showingPanel = showingPanel,
    onePanePanel = ShownPanel.Shell(SidePanel.FILES),
    twoPane = true,
    appContainer = container,
    spacePorts = ports,
    outline = outline,
    debugStack = debugStack,
    notebookCells = notebookCells,
    openDocuments = openDocuments,
    openDocumentPath = null,
    openTabs = emptyList(),
    saveAllEnabled = false,
    browseRequest = null,
    browsedDirectory = "",
  )
}
