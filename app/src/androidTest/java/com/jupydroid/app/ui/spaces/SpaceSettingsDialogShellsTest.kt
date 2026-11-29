package com.jupydroid.app.ui.spaces

import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.domain.model.SpaceConfig
import com.jupydroid.app.domain.model.SpaceSettings
import com.jupydroid.app.domain.model.TERMINAL_SHELL_CATALOG
import com.jupydroid.app.domain.model.TerminalShell
import com.jupydroid.app.theme.JupydroidTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

/**
 * The Space's terminal shell in its Settings: the stored one shown on the control, the Space's
 * probe-installed shells offered, and the one picked handed to Save by its id.
 */
@RunWith(AndroidJUnit4::class)
class SpaceSettingsDialogShellsTest {
  @get:Rule val compose = createComposeRule()

  private var saved: SpaceSettings? = null

  @Test
  fun theStoredShellIsShownByItsName() {
    show(thesis.copy(settings = SpaceSettings(terminalShell = "zsh")))

    compose.onNodeWithContentDescription(defaultShellDescription("zsh")).assertExists()
  }

  /** `missingKernelLabel`'s own mark: a configured shell the live probe does not list says so. */
  @Test
  fun aStoredShellTheChoicesDoNotListIsMarkedMissing() {
    show(
      thesis.copy(settings = SpaceSettings(terminalShell = "zsh")),
      shellChoices = TERMINAL_SHELL_CATALOG.filter { it.id == "sh" },
    )

    compose.onNodeWithContentDescription(defaultShellDescription(missingShellLabel("zsh"))).assertExists()
  }

  @Test
  fun aPickedShellIsSavedByItsId() {
    show(thesis)

    compose.onNodeWithContentDescription(defaultShellDescription("sh")).performClick()
    compose.onNodeWithContentDescription(defaultShellPickDescription("zsh")).performClick()
    compose.onNodeWithText(SAVE_SETTINGS).performClick()

    assertEquals(SpaceSettings(terminalShell = "zsh"), saved)
  }

  /**
   * While the probe is out the field is disabled, and the node that names it must say so on the
   * tree each reader actually reads: the merged one accessibility services see, where the name
   * merges into the node carrying `Disabled` and `OnClick`, and the unmerged one uiautomator and
   * Maestro read, where `disabled()` on the same `semantics` keeps the leaf honest - on the
   * button's own `modifier` the name lands as a sibling that reports enabled regardless.
   */
  @Test
  fun theFieldIsDisabledWhileTheProbeReads() {
    show(thesis, shellChoices = null)

    compose.onNodeWithContentDescription(defaultShellDescription("sh"))
      .assertIsNotEnabled()
      .assertHasClickAction()
    compose.onNodeWithContentDescription(defaultShellDescription("sh"), useUnmergedTree = true)
      .assertIsNotEnabled()
  }

  private fun show(space: SpaceConfig, shellChoices: List<TerminalShell>? = TERMINAL_SHELL_CATALOG) {
    compose.setContent {
      JupydroidTheme {
        SpaceSettingsDialog(space, shellChoices = shellChoices, onSave = { saved = it }, onDismiss = {})
      }
    }
  }

  private companion object {
    val thesis = SpaceConfig(id = "space-1", name = "Thesis", created = Instant.EPOCH)
  }
}
