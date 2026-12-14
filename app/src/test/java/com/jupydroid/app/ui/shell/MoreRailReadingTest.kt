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
 * What the modal More rail draws is one value when the same rail is read twice.
 *
 * [MoreRail] took seven parameters - three readings and four acts - and the readings travel as
 * [MoreRailReading] while the acts travel as [MoreRailAsks] (ADR-0239, ADR-0240). The rail's
 * `WideNavigationRailState` stays a parameter because it is a state object mutated in place.
 *
 * ```
 * MoreRail(state = railState, reading = MoreRailReading(selected = panel, contributions = …), asks = …)
 * ```
 */
class MoreRailReadingTest {
  @Test
  fun theSameReadingTwiceIsOneValue() {
    val first = reading()
    val second = reading()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** The marked row is what the modal rail says is showing, so another panel is another reading. */
  @Test
  fun aRailMarkingAnotherPanelIsAnotherReading() {
    assertNotEquals(reading(), reading(selected = ShownPanel.Shell(SidePanel.SEARCH)))
  }

  /** The contributed rows are the rail's open list, so another list is another reading. */
  @Test
  fun aRailWithOtherContributionsIsAnotherReading() {
    assertNotEquals(reading(), reading(contributions = listOf(contribution("test.other"))))
  }

  private fun reading(
    selected: ShownPanel = ShownPanel.Shell(SidePanel.FILES),
    contributions: List<SidePanelContribution> = listOf(panel),
  ) = MoreRailReading(selected = selected, contributions = contributions)

  private fun contribution(id: String) = SidePanelContribution(id, "Panel", Icons.Filled.AccountTree) {}

  private val panel = contribution("test.panel")
}
