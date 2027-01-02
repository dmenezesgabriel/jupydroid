package com.jupydroid.app.ui.shell

import androidx.compose.material3.WideNavigationRailValue
import androidx.compose.material3.rememberWideNavigationRailState
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.ShownPanel
import com.jupydroid.app.SidePanel
import com.jupydroid.app.ui.setThemedContent
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Settings' one entry point answers to one resource-id at either width, so a flow has a name to tap
 * that no other app on the device can answer to: `id: app-settings` (`SETTINGS_ENTRY_TAG`).
 *
 * The bare name is not enough. On the tablet `tapOn: "Settings"` has opened Android's own Settings
 * app twice - from the launcher's icon and from the taskbar's - and `.maestro/open-settings.yaml`,
 * the sub-flow 37 flows reach Settings through, is where that tap lived.
 */
@RunWith(AndroidJUnit4::class)
class SettingsEntryTagTest {
  @get:Rule val compose = createComposeRule()

  @Test
  fun theTwoPaneRailsGearAnswersToTheSettingsTag() {
    compose.setThemedContent {
      SidePanelRail(
        reading = SidePanelRailReading(
          selected = ShownPanel.Shell(SidePanel.SEARCH),
          contributions = emptyList(),
        ),
        asks = SidePanelRailAsks(
          onChoose = {},
          onOpenLauncher = {},
          onOpenSettings = {},
          onLeaveWorkspace = {},
        ),
      )
    }

    val entry = compose.onNodeWithTag(SETTINGS_ENTRY_TAG)
    entry.assertExists()
  }

  @Test
  fun theOnePaneRailsSettingsRowAnswersToTheSameTag() {
    compose.setThemedContent {
      MoreRail(
        state = rememberWideNavigationRailState(WideNavigationRailValue.Expanded),
        reading = MoreRailReading(
          selected = ShownPanel.Shell(SidePanel.SEARCH),
          contributions = emptyList(),
        ),
        asks = MoreRailAsks(
          onChoose = {},
          onNewTerminal = {},
          onOpenSettings = {},
          onLeaveWorkspace = {},
        ),
      )
    }

    val entry = compose.onNodeWithTag(SETTINGS_ENTRY_TAG)
    entry.assertExists()
  }
}
