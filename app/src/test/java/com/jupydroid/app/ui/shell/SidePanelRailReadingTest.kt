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
 * What the two-pane activity rail draws is one value when the same rail is read twice.
 *
 * [SidePanelRail] took seven parameters - three readings and four acts - and the readings travel
 * as [SidePanelRailReading] while the acts travel as [SidePanelRailAsks] (ADR-0245, ADR-0246).
 *
 * ```
 * SidePanelRail(reading = SidePanelRailReading(selected = panel, contributions = …), asks = …)
 * ```
 */
class SidePanelRailReadingTest {
  @Test
  fun theSameReadingTwiceIsOneValue() {
    val first = reading()
    val second = reading()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** The marked row is what the rail says is showing, so another panel is another reading. */
  @Test
  fun aRailMarkingAnotherPanelIsAnotherReading() {
    assertNotEquals(reading(), reading(selected = ShownPanel.Shell(SidePanel.SEARCH)))
  }

  /** A collapsed area is a state of the rail, so no selection is another reading than one. */
  @Test
  fun aRailWithNoSelectionIsAnotherReading() {
    assertNotEquals(reading(), reading(selected = null))
  }

  /** The contributed panels are the rail's open list, so another list is another reading. */
  @Test
  fun aRailWithOtherContributionsIsAnotherReading() {
    assertNotEquals(reading(), reading(contributions = listOf(contribution("test.other"))))
  }

  private fun reading(
    selected: ShownPanel? = ShownPanel.Shell(SidePanel.FILES),
    contributions: List<SidePanelContribution> = listOf(panel),
  ) = SidePanelRailReading(selected = selected, contributions = contributions)

  private fun contribution(id: String) = SidePanelContribution(id, "Panel", Icons.Filled.AccountTree) {}

  private val panel = contribution("test.panel")
}
