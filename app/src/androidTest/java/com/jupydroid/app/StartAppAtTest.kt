package com.jupydroid.app

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.data.disk.DiskNotebookRepository
import com.jupydroid.app.data.disk.DiskWorkspaceFiles
import com.jupydroid.app.data.disk.DiskWorkspaceRepository
import com.jupydroid.app.data.fake.FakeLauncherSettingsRepository
import com.jupydroid.app.di.AppContainer
import com.jupydroid.app.di.AppProcessWiring
import com.jupydroid.app.di.AppSettingsPorts
import com.jupydroid.app.di.EnteredSpacePorts
import com.jupydroid.app.di.EnteredWorkspacePorts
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

  /**
   * A window the test states is the window the app is laid out in - a dp is 1-3 px per density.
   *
   * **The app's own root is what is measured, not `onRoot()`.** `ForcedSize` reaches the layout as a
   * density override (`DeviceConfigurationOverride.android.kt`, `DensityForcedSize`), so the
   * composition's outer node - the window itself - keeps the panel's size (315dp on `dev36`'s
   * 320dp screen), while the content is laid out at the stated size. Bounds are converted with the
   * measured node's own density, so the app's root answers 900dp and the window answers the panel.
   * The run before this measured `onRoot()`, which asserted the panel: `expected:<900.0> but
   * was:<315.0>` on `dev36`, a claim no fixture can make true because a window cannot be wider than
   * the screen it is drawn on.
   */
  @Test
  fun theWindowTheTestStatesIsTheWindowTheAppIsLaidOutIn() {
    startApp(window = WINDOW) {
      Box(modifier = Modifier.fillMaxSize().testTag(APP_ROOT)) {
        TheApp(testContainer(tempFolder.root))
      }
    }

    val appRoot = compose.onNodeWithTag(APP_ROOT)
    val bounds = appRoot.getUnclippedBoundsInRoot()
    val askedWidth = WINDOW.width
    val askedHeight = WINDOW.height
    val laidOutWidth = bounds.width
    val laidOutHeight = bounds.height
    assertEquals(askedWidth.value, laidOutWidth.value, LAYOUT_TOLERANCE_DP)
    assertEquals(askedHeight.value, laidOutHeight.value, LAYOUT_TOLERANCE_DP)
  }

  private fun startApp(
    window: DpSize? = null,
    app: @Composable () -> Unit = { TheApp(testContainer(tempFolder.root)) },
  ) {
    compose.startAppAt(window, app)
  }

  private companion object {
    const val TIMEOUT_MILLIS = 5_000L

    /** A dp is 1-3 px depending on the device's density, so a laid-out width lands within one. */
    const val LAYOUT_TOLERANCE_DP = 1f

    val WINDOW = windowFor(twoPane = true)

    /** The app's own root inside the window override - see the window test's docstring. */
    const val APP_ROOT = "the-app-root"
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
  settings = AppSettingsPorts(
    launcherSettings = FakeLauncherSettingsRepository(LauncherSettings(launcherSeen = true)),
  ),
  wiring = AppProcessWiring(
    enteredSpacePorts = { _, _ ->
      EnteredSpacePorts(
        workspace = EnteredWorkspacePorts(
          notebookRepository = DiskNotebookRepository(workspaceRoot),
          workspaceRepository = DiskWorkspaceRepository(workspaceRoot),
          workspaceFiles = DiskWorkspaceFiles(workspaceRoot),
        ),
      )
    },
  ),
)

@Composable
private fun TheApp(appContainer: AppContainer) = MainNavigation(
  appContainer = appContainer,
  twoPane = false,
)

private const val TIMEOUT_MILLIS = 5_000L
