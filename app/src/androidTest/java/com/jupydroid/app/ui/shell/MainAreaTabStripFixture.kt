package com.jupydroid.app.ui.shell

import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.navigation3.runtime.NavKey
import com.jupydroid.app.Explorer
import com.jupydroid.app.OpenDocuments
import com.jupydroid.app.data.fake.FakeDocumentCheckpoints
import com.jupydroid.app.data.fake.FakeWorkspaceFiles
import com.jupydroid.app.data.fake.FakeWorkspaceRepository
import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.port.FileNameTakenException
import com.jupydroid.app.domain.port.WorkspaceFiles
import com.jupydroid.app.mainAreaTabs
import com.jupydroid.app.orderedAsOpened
import com.jupydroid.app.ui.setThemedContent
import com.jupydroid.extension.api.RENAME_FIELD_TAG
import org.junit.Rule

/**
 * What every tab-strip suite needs: the strip over a real back stack and open-document
 * map, the recording workspace a rename goes through, and the one-pane window arrow.
 *
 * A base class rather than a function file because what is shared is stateful: the
 * composition rule, the strip's back stack, and the live titles it reads.
 */
open class MainAreaTabStripFixture {
  @get:Rule val compose = createComposeRule()

  /**
   * The workspace the strip's rename goes through - `context.rename` is a contents call, so the
   * fake records the ask rather than moving anything; adoption is the document's own business.
   */
  internal class RecordingFiles : WorkspaceFiles by FakeWorkspaceFiles() {
    val renames = mutableListOf<Pair<String, String>>()
    val overwrites = mutableListOf<Pair<String, String>>()

    /** Set before the tap: the rename then refuses the way a 409 does. */
    var nameIsTaken = false

    /** Set before the tap: the disk refuses for any other reason, as `DiskWorkspaceFiles` does. */
    var renameRefusal: Throwable? = null
    var overwriteRefusal: Throwable? = null

    override suspend fun rename(path: String, name: String): String {
      if (nameIsTaken) throw FileNameTakenException(name)
      renameRefusal?.let { throw it }
      renames += path to name
      return movedTo(path, name)
    }

    override suspend fun overwrite(path: String, name: String): String {
      overwriteRefusal?.let { throw it }
      overwrites += path to name
      return movedTo(path, name)
    }

    /** `idBeside` - the name joined onto the folder, never treated as a path of its own. */
    private fun movedTo(path: String, name: String): String {
      val folder = path.substringBeforeLast('/', missingDelimiterValue = "")
      if (folder.isEmpty()) return name
      return "$folder/$name"
    }
  }

  internal var backStack = mutableStateListOf<NavKey>()
  internal val open = OpenDocuments()
  internal val workspace = RecordingFiles()
  internal val paths = mutableStateMapOf<NavKey, String>()
  internal val liveTitles = mutableStateMapOf<NavKey, String>()

  internal fun strip(vararg entries: NavKey, twoPane: Boolean = true, root: NavKey = Explorer(BASE_SPACE.id)) {
    backStack = mutableStateListOf(root, *entries)
    compose.setThemedContent {
      // The same reconcile `MainNavigation` runs: the strip is handed opening order while the
      // stack keeps its own, which is what the activation tests below are exercising.
      val order = remember { mutableStateListOf<NavKey>() }
      val tabs = backStack.mainAreaTabs().orderedAsOpened(order)
      LaunchedEffect(tabs) {
        order.clear()
        order.addAll(tabs)
      }
      // The gate `MainNavigation` mounts for it - the strip's closes run through it.
      val closeTab = rememberMainAreaCloseGate(backStack, tabs, open, paths).closeTab
      TabbedDocumentPane(
        setup = stripSetup(tabs, twoPane),
        asks = TabbedDocumentPaneAsks(onCloseTab = closeTab, onOpenDocument = {}),
      ) {
        Text("the document")
      }
    }
  }

  private fun stripSetup(tabs: List<NavKey>, twoPane: Boolean) = TabbedDocumentPaneSetup(
    backStack = backStack,
    openDocuments = open,
    openDocumentPaths = paths,
    tabs = tabs,
    liveTabTitles = liveTitles,
    workspaceRepository = FakeWorkspaceRepository(),
    workspaceFiles = workspace,
    twoPane = twoPane,
    documentCheckpoints = FakeDocumentCheckpoints(),
  )

  internal fun tab(title: String) = compose.onNodeWithContentDescription("Tab: $title")

  internal fun closeTab(title: String) = compose.onNodeWithContentDescription("Close tab: $title")

  internal fun renameTab(title: String, to: String) {
    compose.tabInReach(title).performTouchInput { longClick() }
    compose.onNodeWithText("Rename…").performClick()
    compose.onNodeWithTag(RENAME_FIELD_TAG).performTextClearance()
    compose.onNodeWithTag(RENAME_FIELD_TAG).performTextInput(to)
    compose.onNodeWithText("Rename").performClick()
  }
}
