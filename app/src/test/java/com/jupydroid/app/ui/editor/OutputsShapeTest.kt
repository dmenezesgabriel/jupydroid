package com.jupydroid.app.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Which of the output area's three drawings a cell asks for: the collapsed fold, the
 * height-bounded scrolled box, or the whole thing.
 *
 * Two independent toggles name three states, so the choice is a value rather than a `when`
 * with a fallback arm - and, being a value, it is argued on the JVM instead of only on a device.
 */
class OutputsShapeTest {
  /** Collapsed beats scrolled, exactly as the drawing did: there is no height to bound when nothing is drawn. */
  @Test
  fun aCollapsedAreaIsCollapsedWhateverElseIsSet() {
    assertEquals(OutputsShape.COLLAPSED, outputsShapeOf(hidden = true, scrolled = false))
    assertEquals(OutputsShape.COLLAPSED, outputsShapeOf(hidden = true, scrolled = true))
  }

  @Test
  fun anExpandedScrolledAreaIsScrolled() {
    assertEquals(OutputsShape.SCROLLED, outputsShapeOf(hidden = false, scrolled = true))
  }

  @Test
  fun anAreaWithNeitherToggleDrawsWhole() {
    assertEquals(OutputsShape.WHOLE, outputsShapeOf(hidden = false, scrolled = false))
  }
}
