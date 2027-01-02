package com.jupydroid.app.ui.editor

import android.view.View
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inspector.WindowInspector
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.domain.model.Cell
import com.jupydroid.app.domain.model.CellKind
import com.jupydroid.app.theme.JupydroidTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A bottom sheet is a window of its own, so the status bar's icons answer to what *it* sets, not to
 * what `enableEdgeToEdge()` set on the activity (ADR-0094). Left alone, the icons were dark on the
 * dimmed dark theme: 1.07:1 on a phone.
 *
 * The theme is forced by `JupydroidTheme(darkTheme = ...)` and not by the device's night mode,
 * because the sheet must follow the app's choice, which is what the Theme row stores.
 */
@RunWith(AndroidJUnit4::class)
class SheetStatusBarAppearanceTest {
  @get:Rule val compose = createAndroidComposeRule<ComponentActivity>()

  @Test
  fun theTableOfContentsSheetOnTheDarkThemeDrawsLightIcons() {
    assertSheetStatusBarIcons(darkTheme = true) { tableOfContentsSheet() }
  }

  @Test
  fun theTableOfContentsSheetOnTheLightThemeDrawsDarkIcons() {
    assertSheetStatusBarIcons(darkTheme = false) { tableOfContentsSheet() }
  }

  @Test
  fun theCellActionSheetOnTheDarkThemeDrawsLightIcons() {
    assertSheetStatusBarIcons(darkTheme = true) { cellActionSheet() }
  }

  @Test
  fun theCellActionSheetOnTheLightThemeDrawsDarkIcons() {
    assertSheetStatusBarIcons(darkTheme = false) { cellActionSheet() }
  }

  private fun assertSheetStatusBarIcons(darkTheme: Boolean, sheet: @Composable () -> Unit) {
    compose.setContent { JupydroidTheme(darkTheme = darkTheme, content = sheet) }
    compose.waitForIdle()

    // `APPEARANCE_LIGHT_STATUS_BARS` means a light bar, and so dark icons.
    val wantsDarkIcons = !darkTheme
    assertEquals(
      "status-bar icons under the sheet on the ${"dark".takeIf { darkTheme } ?: "light"} theme: dark icons?",
      wantsDarkIcons,
      sheetWindowView().windowInsetsController!!.drawsDarkStatusBarIcons(),
    )
  }

  /**
   * The sheet's own window: the one *application* window the activity does not own.
   *
   * Not simply "the window that is not the activity's", which is what this asked for until the
   * library changed under it: Material3 1.4.0 draws a sheet's drag handle through
   * `SheetDefaults.DragHandleWithTooltip`, whose `TooltipBox` hosts the tooltip in a `Popup` - a
   * `TYPE_APPLICATION_PANEL` window beside the sheet's own `TYPE_APPLICATION` one, so every root
   * view of the process is one more than the sheet. The tooltip is the library's affordance and
   * not a second sheet, so the window *type* is what selects, and exactly one is still asserted.
   */
  private fun sheetWindowView(): View {
    val activityRoot = compose.activity.window.decorView
    val sheets = WindowInspector.getGlobalWindowViews()
      .filter { it !== activityRoot && it.windowType() == WindowManager.LayoutParams.TYPE_APPLICATION }
    assertEquals("application windows other than the activity's: $sheets, expected exactly the sheet", 1, sheets.size)
    return sheets.single()
  }

  /** Which kind of window a root view is: the sheet's own, or a popup's. */
  private fun View.windowType(): Int? = (layoutParams as? WindowManager.LayoutParams)?.type

  private fun WindowInsetsController.drawsDarkStatusBarIcons(): Boolean =
    systemBarsAppearance and WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS != 0

  @Composable
  private fun tableOfContentsSheet() {
    TableOfContentsPanel(
      reading = TableOfContentsReading(
        expanded = true,
        headings = listOf(TocHeading("h1", 1, "Chapter one")),
        presentation = CellActionPresentation.SHEET,
      ),
      asks = TableOfContentsAsks(onHeadingSelected = {}, onDismiss = {}),
    )
  }

  @Composable
  private fun cellActionSheet() {
    CellActions(
      state = CellActionState(cell = Cell(id = "c1", kind = CellKind.CODE, source = "print(1)")),
      expanded = true,
      onDismiss = {},
      onAction = {},
      presentation = CellActionPresentation.SHEET,
    )
  }
}
