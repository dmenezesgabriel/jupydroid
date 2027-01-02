package com.jupydroid.app.ui.spaces

import androidx.compose.ui.test.assertCountEquals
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
import com.jupydroid.app.domain.model.TERMINAL_TOOL_CATALOG
import com.jupydroid.app.ui.setThemedContent
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

/**
 * The Tools section beside Harnesses and Shells: the official Colab CLI's row lists with its live
 * probe answer, expands to what installing adds and the script's exact bytes, and its Install is
 * pressable only for a missing entry and hands that entry to the installer.
 */
@RunWith(AndroidJUnit4::class)
class SpaceSettingsDialogToolsTest {
  @get:Rule val compose = createComposeRule()

  private val installs = mutableListOf<CatalogEntry>()
  private val colab = TERMINAL_TOOL_CATALOG.first { it.id == "google-colab-cli" }

  @Test
  fun theToolsSectionListsEveryCatalogTool() {
    show(
      stateOf(
        row(colab, CatalogProbeState.Answered(CatalogPresence.NotInstalled)),
      ),
    )

    val section = compose.onNodeWithTag(SPACE_TOOLS_TAG)
    section.performScrollTo()
    section.assertExists()
    val named = compose.onNode(toolRow("Colab CLI"))
    named.assertExists()
    val absent = compose.onNode(toolRow("Not installed"))
    absent.assertExists()
  }

  @Test
  fun aMissingToolsRowExpandsToWhatItAddsAndTheScript() {
    val script = "#!/bin/sh\npython3 -m pip install 'google-colab-cli==0.8.1'"
    show(
      stateOf(
        row(colab, CatalogProbeState.Answered(CatalogPresence.NotInstalled), CatalogScriptState.Ready(script)),
      ),
    )
    val scriptLine = compose.onNodeWithText("google-colab-cli==0.8.1", substring = true)
    scriptLine.assertDoesNotExist()
    val header = compose.onNode(toolRow("Colab CLI"))
    header.performScrollTo()
    header.performClick()
    val summary = compose.onNodeWithText(colab.whatItAdds)
    summary.assertExists()
    val shownScript = compose.onNodeWithText("google-colab-cli==0.8.1", substring = true)
    shownScript.assertExists()
  }

  @Test
  fun aMissingToolsInstallIsPressableAndHandsTheEntry() {
    show(stateOf(row(colab, CatalogProbeState.Answered(CatalogPresence.NotInstalled))))

    val install = compose.onNodeWithContentDescription(installLabel("Colab CLI"))
    install.performScrollTo()
    install.performClick()

    assertEquals(listOf(colab), installs)
  }

  @Test
  fun anInstalledToolOffersNoInstall() {
    show(stateOf(row(colab, CatalogProbeState.Answered(CatalogPresence.Installed(null)))))

    val section = compose.onNodeWithTag(SPACE_TOOLS_TAG)
    section.performScrollTo()
    section.assertExists()
    val installsShown = compose.onAllNodesWithContentDescription(installLabel("Colab CLI"))
    installsShown.assertCountEquals(0)
  }

  private fun toolRow(text: String) = hasText(text) and hasAnyAncestor(hasTestTag(SPACE_TOOLS_TAG))

  private fun stateOf(vararg rows: CatalogRowState) = CatalogInstallsState(rows.toList())

  private fun row(
    entry: CatalogEntry,
    probe: CatalogProbeState,
    script: CatalogScriptState = CatalogScriptState.Loading,
  ) = CatalogRowState(entry = entry, probe = probe, script = script)

  private fun show(tools: CatalogInstallsState) {
    compose.setThemedContent {
      SpaceSettingsDialog(
        reading = SpaceSettingsDialogReading(
          space = SpaceConfig(id = "space-1", name = "Thesis", created = Instant.EPOCH),
          tools = tools,
        ),
        asks = SpaceSettingsDialogAsks(
          onSave = {},
          onDismiss = {},
          onToolInstall = { installs += it },
        ),
      )
    }
  }
}
