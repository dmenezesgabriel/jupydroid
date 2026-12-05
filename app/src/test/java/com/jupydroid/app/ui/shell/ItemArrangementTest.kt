package com.jupydroid.app.ui.shell

import androidx.compose.material3.ShortNavigationBarArrangement
import androidx.compose.ui.unit.dp
import androidx.window.core.layout.WindowSizeClass
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Where the one-pane bar puts its items: Material's own medium-width lower bound, off a bare `Dp`
 * so the seam a test drives is the one the bar reads.
 */
class ItemArrangementTest {
  private val mediumLowerBound = WindowSizeClass.WIDTH_DP_MEDIUM_LOWER_BOUND.dp

  @Test
  fun aMediumWidthGroupsTheItemsCentred() {
    assertEquals(ShortNavigationBarArrangement.Centered, itemArrangementAt(mediumLowerBound))
    assertEquals(ShortNavigationBarArrangement.Centered, itemArrangementAt(mediumLowerBound + 320.dp))
  }

  @Test
  fun aNarrowBarSpreadsThemEvenly() {
    assertEquals(ShortNavigationBarArrangement.EqualWeight, itemArrangementAt(mediumLowerBound - 1.dp))
  }
}
