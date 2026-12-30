package com.jupydroid.app.ui.shell

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import com.jupydroid.app.ShownPanel
import com.jupydroid.app.SidePanel
import com.jupydroid.extension.api.SidePanelContribution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What the one-pane activity bar draws is one value when the same bar is read twice.
 *
 * [SidePanelBar] took eight parameters - two readings, five acts and its modifier - and the
 * readings travel as [SidePanelBarReading] while the acts travel as [SidePanelBarAsks]
 * (ADR-0245, ADR-0246).
 *
 * ```
 * SidePanelBar(reading = SidePanelBarReading(selected = panel, contributions = …), asks = …)
 * ```
 */
class SidePanelBarReadingTest {
  @Test
  fun theSameReadingTwiceIsOneValue() {
    val first = reading()
    val second = reading()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** The marked item is what the bar says is showing, so another panel is another reading. */
  @Test
  fun aBarMarkingAnotherPanelIsAnotherReading() {
    assertNotEquals(reading(), reading(selected = ShownPanel.Shell(SidePanel.SEARCH)))
  }

  /** The contributed panels are what the bar's More lists, so another list is another reading. */
  @Test
  fun aBarWithOtherContributionsIsAnotherReading() {
    assertNotEquals(reading(), reading(contributions = listOf(contribution("test.other"))))
  }

  private fun reading(
    selected: ShownPanel = ShownPanel.Shell(SidePanel.FILES),
    contributions: List<SidePanelContribution> = listOf(panel),
  ) = SidePanelBarReading(selected = selected, contributions = contributions)

  private fun contribution(id: String) = SidePanelContribution(id, "Panel", Icons.Filled.AccountTree) {}

  private val panel = contribution("test.panel")
}
