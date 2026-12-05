package com.jupydroid.app

import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.DeviceConfigurationOverride
import androidx.compose.ui.test.ForcedSize
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.unit.DpSize
import androidx.test.ext.junit.rules.ActivityScenarioRule
import com.jupydroid.app.theme.JupydroidTheme

/**
 * Composes [app] as the app itself is composed: under `JupydroidTheme`, in a window of [window]
 * when the test names one.
 *
 * The fixture calls `setContent` rather than wrapping a composition, because it *is* the
 * environment rather than one more layer over it - the same reason `setThemedContent` exists
 * (`ui/ThemedContent.kt`). `setContent { DeviceConfigurationOverride(…) { JupydroidTheme { … } } }`
 * restated at every call site is a second home for the app's theme and for the order the window
 * override runs in, and the stack pushes each app's own content past the two levels a reader is
 * promised (ADR-0188). The app's own arguments stay at the call site: a test that names an
 * `outline`, an `openDocuments` or a `twoPane` states that itself.
 *
 * ```
 * compose.startAppAt(windowFor(twoPane = true)) {
 *   MainNavigation(appContainer = container, sharedNotebook = null, onImportConsumed = {}, twoPane = true)
 * }
 * ```
 */
internal fun ComposeContentTestRule.startAppAt(window: DpSize? = null, app: @Composable () -> Unit) =
  setContent { ThemedWindow(window, app) }

/**
 * [startAppAt] in the activity a recreation test replaced.
 *
 * A relaunch builds a new activity whose window has no content until something fills it, so the
 * recreation tests compose through `activity.setContent` rather than the rule's - which is a
 * second home for the same environment, and the reason this form exists.
 *
 * ```
 * compose.activityRule.scenario.recreate()
 * compose.startAppAt { MainNavigation(…) }
 * ```
 */
internal fun AndroidComposeTestRule<ActivityScenarioRule<ComponentActivity>, ComponentActivity>.startAppAt(
  window: DpSize? = null,
  app: @Composable () -> Unit,
) {
  val scenario = activityRule.scenario
  scenario.onActivity { activity -> activity.setContent { ThemedWindow(window, app) } }
}

/** The one environment: the window the app is measured in, then the theme, then the app. */
@Composable
private fun ThemedWindow(window: DpSize?, app: @Composable () -> Unit) {
  if (window == null) {
    JupydroidTheme { app() }
    return
  }
  DeviceConfigurationOverride(DeviceConfigurationOverride.ForcedSize(window)) {
    JupydroidTheme { app() }
  }
}
