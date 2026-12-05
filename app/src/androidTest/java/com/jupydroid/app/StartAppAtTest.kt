package com.jupydroid.app

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.data.disk.DiskNotebookRepository
import com.jupydroid.app.data.disk.DiskWorkspaceFiles
import com.jupydroid.app.data.disk.DiskWorkspaceRepository
import com.jupydroid.app.data.fake.FakeLauncherSettingsRepository
import com.jupydroid.app.di.AppContainer
import com.jupydroid.app.di.EnteredSpacePorts
import com.jupydroid.app.domain.model.LauncherSettings
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File

/**
 * The suite's app fixture starts the app where the test says: the route [MainNavigation] opens on,
 * in the window the test names when it names one.
 *
 * Instrumented rather than JVM because both halves are facts about a real composition: the Spaces
 * home is what a real `AppContainer` routes to, and a forced window is measured by the layout it
 * produces, not by the value that was passed in.
 */
@RunWith(AndroidJUnit4::class)
class StartAppAtTest {
  @get:Rule val compose = createComposeRule()

  @get:Rule val tempFolder = TemporaryFolder()

  /** The app opens on the Spaces home: the fixture starts `MainNavigation`, not one screen of it. */
  @Test
  fun theAppStartsOnTheSpacesHome() {
    startApp()
    compose.waitUntilTheBaseSpacesOpenControl()

    val open = compose.onNodeWithContentDescription(OPEN_BASE_SPACE)
    open.assertIsDisplayed()
  }

  /** A window the test states is the window the app is laid out in - a dp is 1-3 px per density. */
  @Test
  fun theWindowTheTestStatesIsTheWindowTheAppIsLaidOutIn() {
    startApp(window = WINDOW)

    val root = compose.onRoot()
    val bounds = root.getUnclippedBoundsInRoot()
    val asked = WINDOW.width
    val laidOut = bounds.width
    assertEquals(asked.value, laidOut.value, LAYOUT_TOLERANCE_DP)
  }

  private fun startApp(window: DpSize? = null) {
    val workspaceRoot = tempFolder.root
    compose.startAppAt(window) { TheApp(testContainer(workspaceRoot)) }
  }

  private companion object {
    const val TIMEOUT_MILLIS = 5_000L

    /** A dp is 1-3 px depending on the device's density, so a laid-out width lands within one. */
    const val LAYOUT_TOLERANCE_DP = 1f

    val WINDOW = windowFor(twoPane = true)
  }
}

/**
 * The fixture's second form composes into the activity a recreation test replaced, which is what
 * makes a relaunch assertable: the new activity has no content until something fills it.
 */
@RunWith(AndroidJUnit4::class)
class StartAppAtRecreationTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  @get:Rule val tempFolder = TemporaryFolder()

  @Test
  fun aRecreatedActivityDrawsTheAppAgain() {
    startApp()
    compose.waitUntilTheBaseSpacesOpenControl()

    val rule = compose.activityRule
    val scenario = rule.scenario
    scenario.recreate()

    startApp()
    compose.waitUntilTheBaseSpacesOpenControl()
    val open = compose.onNodeWithContentDescription(OPEN_BASE_SPACE)
    open.assertIsDisplayed()
  }

  private fun startApp() {
    val workspaceRoot = tempFolder.root
    compose.startAppAt { TheApp(testContainer(workspaceRoot)) }
  }
}

private fun ComposeContentTestRule.waitUntilTheBaseSpacesOpenControl() = waitUntil(TIMEOUT_MILLIS) {
  val openControls = onAllNodesWithContentDescription(OPEN_BASE_SPACE)
  val nodes = openControls.fetchSemanticsNodes()
  nodes.isNotEmpty()
}

private fun testContainer(workspaceRoot: File) = AppContainer(
  launcherSettings = FakeLauncherSettingsRepository(LauncherSettings(launcherSeen = true)),
  enteredSpacePorts = { _, _ ->
    EnteredSpacePorts(
      notebookRepository = DiskNotebookRepository(workspaceRoot),
      workspaceRepository = DiskWorkspaceRepository(workspaceRoot),
      workspaceFiles = DiskWorkspaceFiles(workspaceRoot),
    )
  },
)

@Composable
private fun TheApp(appContainer: AppContainer) = MainNavigation(
  appContainer = appContainer,
  sharedNotebook = null,
  onImportConsumed = {},
  twoPane = false,
)

private const val TIMEOUT_MILLIS = 5_000L
