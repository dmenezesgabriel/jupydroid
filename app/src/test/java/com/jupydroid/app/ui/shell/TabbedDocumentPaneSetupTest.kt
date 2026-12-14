package com.jupydroid.app.ui.shell

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.navigation3.runtime.NavKey
import com.jupydroid.app.Editor
import com.jupydroid.app.OpenDocuments
import com.jupydroid.app.Terminal
import com.jupydroid.app.data.fake.FakeDocumentCheckpoints
import com.jupydroid.app.data.fake.FakeWorkspaceFiles
import com.jupydroid.app.data.fake.FakeWorkspaceRepository
import com.jupydroid.extension.api.DocumentContribution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What one tabbed document pane is built from is one value when the same pane is set up twice.
 *
 * [TabbedDocumentPane] took fifteen parameters - ten readings, four acts and its content slot -
 * and the readings travel as [TabbedDocumentPaneSetup] while the acts travel as
 * [TabbedDocumentPaneAsks] (ADR-0239, ADR-0241).
 *
 * ```
 * TabbedDocumentPane(setup = TabbedDocumentPaneSetup(tabs = …, …), asks = …, content = { … })
 * ```
 */
class TabbedDocumentPaneSetupTest {
  @Test
  fun theSameSetupTwiceIsOneValue() {
    val first = setup()
    val second = setup()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** The stack, the open tabs and the registry are what the pane's strip and dialogs read. */
  @Test
  fun anotherStackTabOrderOrRegistryIsAnotherSetup() {
    assertNotEquals(setup(), setup().copy(backStack = mutableStateListOf(Editor("other.ipynb"))))
    assertNotEquals(setup(), setup().copy(tabs = listOf(Terminal("1"))))
    assertNotEquals(setup(), setup().copy(openDocuments = OpenDocuments()))
  }

  /** The live paths and titles are read for every tab's label and rename target. */
  @Test
  fun anotherLivePathOrTitleIsAnotherSetup() {
    assertNotEquals(
      setup(),
      setup().copy(openDocumentPaths = mutableStateMapOf(Editor("notes.ipynb") to "notes.ipynb")),
    )
    assertNotEquals(setup(), setup().copy(liveTabTitles = mapOf(Editor("notes.ipynb") to "Live")))
  }

  /** The repositories, checkpoint store and contributions are the pane's collaborators. */
  @Test
  fun anotherCollaboratorIsAnotherSetup() {
    assertNotEquals(setup(), setup().copy(workspaceRepository = FakeWorkspaceRepository()))
    assertNotEquals(setup(), setup().copy(workspaceFiles = FakeWorkspaceFiles()))
    assertNotEquals(setup(), setup().copy(documentCheckpoints = FakeDocumentCheckpoints()))
    assertNotEquals(setup(), setup().copy(documentContributions = listOf(contribution)))
  }

  /** The width fact decides whether the strip leads with the one-pane Up arrow. */
  @Test
  fun anotherPaneCountIsAnotherSetup() {
    assertNotEquals(setup(), setup().copy(twoPane = false))
  }

  /** The optional collaborators a pane can omit are the same values every time. */
  @Test
  fun theDefaultsACallerMayOmitAreTheSameValueEveryTime() {
    val first = setup()
    val second = setup()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  private fun setup() = TabbedDocumentPaneSetup(
    backStack = backStack,
    openDocuments = openDocuments,
    openDocumentPaths = openDocumentPaths,
    tabs = tabs,
    liveTabTitles = liveTabTitles,
    workspaceRepository = workspaceRepository,
    workspaceFiles = workspaceFiles,
    documentCheckpoints = documentCheckpoints,
  )

  private val backStack = mutableStateListOf<NavKey>(Editor("notes.ipynb"))
  private val openDocuments = OpenDocuments()
  private val openDocumentPaths = mutableStateMapOf<NavKey, String>(Editor("notes.ipynb") to "notes.ipynb")
  private val tabs: List<NavKey> = listOf(Editor("notes.ipynb"))
  private val liveTabTitles: Map<NavKey, String> = emptyMap()
  private val workspaceRepository = FakeWorkspaceRepository()
  private val workspaceFiles = FakeWorkspaceFiles()
  private val documentCheckpoints = FakeDocumentCheckpoints()
  private val contribution = DocumentContribution("test.chat", ".chat", Icons.Filled.AccountTree) { _, _ -> }
}
