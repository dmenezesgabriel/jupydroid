package com.jupydroid.app

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.espresso.Espresso
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.data.disk.DiskNotebookRepository
import com.jupydroid.app.data.disk.DiskRecentDocumentsFile
import com.jupydroid.app.data.disk.DiskRecentDocumentsRepository
import com.jupydroid.app.data.disk.DiskWorkspaceFiles
import com.jupydroid.app.data.disk.DiskWorkspaceRepository
import com.jupydroid.app.data.fake.FakeLauncherSettingsRepository
import com.jupydroid.app.di.AppContainer
import com.jupydroid.app.di.AppProcessWiring
import com.jupydroid.app.di.AppSettingsPorts
import com.jupydroid.app.di.EnteredSpacePorts
import com.jupydroid.app.di.EnteredWorkspacePorts
import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.model.LauncherSettings
import com.jupydroid.app.ui.settings.LICENCES
import com.jupydroid.app.ui.settings.LICENCES_SCREEN_TAG
import com.jupydroid.app.ui.settings.SETTINGS_SCREEN_TAG
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

/**
 * Settings is reachable from every panel - the rail's foot beside two panes, the foot of the modal
 * rail behind the bottom bar's More at one (ADR-0109) - and Back returns to the panel.
 * `TerminalNavigationTest`'s reach-then-Back shape is the precedent this mirrors.
 */
@RunWith(AndroidJUnit4::class)
class SettingsNavigationTest {
  @get:Rule val compose = createComposeRule()

  @get:Rule val temp = TemporaryFolder()

  @get:Rule val state = TemporaryFolder()

  @Test
  fun atOnePaneSettingsOpensFromMoreAndBackReturnsToFiles() {
    startApp()
    // The Files bar has no gear of its own: one screen, one Settings, and it is behind More.
    compose.onAllNodesWithContentDescription("Settings").assertCountEquals(0)

    compose.onNodeWithContentDescription("More").performClick()
    compose.onNodeWithText("Settings").performClick()
    waitForTag(SETTINGS_SCREEN_TAG)

    compose.onNodeWithContentDescription("Back to files").performClick()
    waitForTag(SETTINGS_SCREEN_TAG, present = false)
    compose.onNodeWithContentDescription("Files").assertIsSelected()
  }

  /** The case the Files bar's gear could not reach: Settings with Search showing, and back to it. */
  @Test
  fun atOnePaneSettingsOpensFromMoreWithSearchShowing() {
    startApp()
    compose.onNodeWithContentDescription("Search").performClick()

    compose.onNodeWithContentDescription("More").performClick()
    compose.onNodeWithText("Settings").performClick()
    waitForTag(SETTINGS_SCREEN_TAG)

    Espresso.pressBack()
    waitForTag(SETTINGS_SCREEN_TAG, present = false)
    compose.onNodeWithContentDescription("Search").assertIsSelected()
  }

  /**
   * Beside two panes, Settings opens with Search on the side, from the rail's foot (ADR-0109) - and
   * the rail's gear is the only one, since the Files bar no longer draws its own there.
   */
  @Test
  fun atTwoPanesSettingsOpensFromTheRailWithSearchShowing() {
    startApp(twoPane = true)
    compose.onAllNodesWithContentDescription("Settings").assertCountEquals(1)

    compose.onNodeWithContentDescription("Search").performClick()
    compose.onNodeWithContentDescription("Settings").performClick()

    waitForTag(SETTINGS_SCREEN_TAG)
    compose.onNodeWithContentDescription("Search").assertIsSelected()
  }

  /** Licences opens over Settings, so Back from it lands on Settings and not on the files beneath. */
  @Test
  fun atOnePaneLicencesOpensFromSettingsAndBackReturnsToSettings() {
    startApp()
    compose.onNodeWithContentDescription("More").performClick()
    compose.onNodeWithText("Settings").performClick()
    waitForTag(SETTINGS_SCREEN_TAG)

    compose.onNodeWithText(LICENCES).performScrollTo().performClick()
    waitForTag(LICENCES_SCREEN_TAG)

    Espresso.pressBack()
    waitForTag(LICENCES_SCREEN_TAG, present = false)
    waitForTag(SETTINGS_SCREEN_TAG)
  }

  private fun startApp(twoPane: Boolean = false) {
    compose.startAppAt {
      MainNavigation(
        appContainer = AppContainer(
          settings = AppSettingsPorts(
            launcherSettings = FakeLauncherSettingsRepository(LauncherSettings(launcherSeen = true)),
          ),
          wiring = AppProcessWiring(
            enteredSpacePorts = { _, _ ->
              EnteredSpacePorts(
                workspace = EnteredWorkspacePorts(
                  notebookRepository = DiskNotebookRepository(temp.root),
                  workspaceRepository = DiskWorkspaceRepository(temp.root),
                  workspaceFiles = DiskWorkspaceFiles(temp.root),
                  recentDocuments = DiskRecentDocumentsRepository(
                    DiskRecentDocumentsFile(state.root),
                    BASE_SPACE.id,
                    temp.root,
                  ),
                ),
              )
            },
          ),
        ),
        // Single pane by default: the explorer and Settings share the window otherwise, and
        // "opened" would already be true before the tap.
        twoPane = twoPane,
      )
    }
    compose.enterBaseSpace()
  }

  private fun waitForTag(tag: String, present: Boolean = true) = compose.waitUntil(TIMEOUT_MILLIS) {
    compose.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty() == present
  }

  private companion object {
    const val TIMEOUT_MILLIS = 5_000L
  }
}
