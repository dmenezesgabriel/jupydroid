package com.jupydroid.app.ui.spaces

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertHasClickAction
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.domain.model.CatalogEntry
import com.jupydroid.app.domain.model.CatalogPresence
import com.jupydroid.app.domain.model.SpaceConfig
import com.jupydroid.app.domain.model.SpaceSettings
import com.jupydroid.app.domain.model.TERMINAL_SHELL_CATALOG
import com.jupydroid.app.domain.model.TerminalShell
import com.jupydroid.app.ui.setThemedContent
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

/**
 * The Space's terminal shell in its Settings: the stored one shown on the control, the Space's
 * probe-installed shells offered, and the one picked handed to Save by its id - and beside the
 * Harnesses section, the Shells one: every catalog shell's live probe answer, expandable to the
 * script's own bytes, its Install pressable.
 */
@RunWith(AndroidJUnit4::class)
class SpaceSettingsDialogShellsTest {
  @get:Rule val compose = createComposeRule()

  private var saved: SpaceSettings? = null
  private val installs = mutableListOf<CatalogEntry>()

  private val sh = TERMINAL_SHELL_CATALOG.first { it.id == "sh" }
  private val zsh = TERMINAL_SHELL_CATALOG.first { it.id == "zsh" }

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

  /**
   * Both catalog rows under their own heading: [sh]'s exact text is also the field's own
   * control, so the row is found inside the section's tagged subtree rather than by text alone.
   */
  @Test
  fun theShellsSectionListsEveryCatalogShell() {
    show(
      thesis,
      shells = stateOf(
        row(sh, CatalogProbeState.Answered(CatalogPresence.Installed(null))),
        row(zsh, CatalogProbeState.Answered(CatalogPresence.NotInstalled)),
      ),
    )

    compose.onNodeWithTag(SPACE_SHELLS_TAG).performScrollTo().assertExists()
    compose.onNode(shellRow("sh")).assertExists()
    compose.onNode(shellRow("zsh")).assertExists()
    compose.onNode(shellRow("Installed")).assertExists()
    compose.onNode(shellRow("Not installed")).assertExists()
  }

  /** The row's twistie opens what installing adds and the script's exact bytes. */
  @Test
  fun theShellsRowExpandsToWhatItAddsAndTheScript() {
    val script = "#!/bin/sh\napk add zsh oh-my-zsh zsh-autosuggestions"
    show(
      thesis,
      shells = stateOf(
        row(
          zsh,
          CatalogProbeState.Answered(CatalogPresence.NotInstalled),
          script = CatalogScriptState.Ready(script),
        ),
      ),
    )

    compose.onNodeWithText("apk add zsh oh-my-zsh zsh-autosuggestions", substring = true)
      .assertDoesNotExist()
    compose.onNode(shellRow("zsh")).performScrollTo().performClick()

    compose.onNodeWithText(zsh.whatItAdds).assertExists()
    compose.onNodeWithText("apk add zsh oh-my-zsh zsh-autosuggestions", substring = true).assertExists()
  }

  /** Install is pressable on a shell the probe found missing, and hands that entry over. */
  @Test
  fun aMissingShellsInstallIsPressableAndHandsTheEntry() {
    show(
      thesis,
      shells = stateOf(row(zsh, CatalogProbeState.Answered(CatalogPresence.NotInstalled))),
    )

    compose.onNodeWithContentDescription(installLabel("zsh")).performScrollTo().performClick()

    assertEquals(listOf(zsh), installs)
  }

  /**
   * No Install on a shell the image already ships, missing probe answer or not - and none on an
   * installable one the probe answered Installed for.
   */
  @Test
  fun aShippedShellAndAnInstalledOneOfferNoInstall() {
    show(
      thesis,
      shells = stateOf(
        row(sh, CatalogProbeState.Answered(CatalogPresence.NotInstalled)),
        row(zsh, CatalogProbeState.Answered(CatalogPresence.Installed(null))),
      ),
    )

    compose.onNodeWithTag(SPACE_SHELLS_TAG).performScrollTo().assertExists()
    compose.onAllNodesWithContentDescription(installLabel("sh")).assertCountEquals(0)
    compose.onAllNodesWithContentDescription(installLabel("zsh")).assertCountEquals(0)
  }

  /** A row of the shells section: the merged header node carries the name and the probe's words. */
  private fun shellRow(text: String) = hasText(text) and hasAnyAncestor(hasTestTag(SPACE_SHELLS_TAG))

  private fun stateOf(vararg rows: CatalogRowState) = CatalogInstallsState(rows.toList())

  private fun row(
    entry: CatalogEntry,
    probe: CatalogProbeState,
    script: CatalogScriptState = CatalogScriptState.Loading,
  ) = CatalogRowState(entry = entry, probe = probe, script = script)

  private fun show(
    space: SpaceConfig,
    shellChoices: List<TerminalShell>? = TERMINAL_SHELL_CATALOG,
    shells: CatalogInstallsState? = null,
  ) {
    compose.setThemedContent {
      SpaceSettingsDialog(
        reading = SpaceSettingsDialogReading(
          space = space,
          shellChoices = shellChoices,
          shells = shells,
        ),
        asks = SpaceSettingsDialogAsks(
          onSave = { saved = it },
          onDismiss = {},
          onShellInstall = { installs += it },
        ),
      )
    }
  }

  private companion object {
    val thesis = SpaceConfig(id = "space-1", name = "Thesis", created = Instant.EPOCH)
  }
}
