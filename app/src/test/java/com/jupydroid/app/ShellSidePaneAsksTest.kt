package com.jupydroid.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What the shell asks of its own panes is one value, so the pane's acts compare equal across the
 * shell's recompositions (ADR-0246). The shell owns every act it passes, so none is built by the pane.
 */
class ShellSidePaneAsksTest {
  private val onChoosePanel: (ShownPanel) -> Unit = {}

  @Test
  fun theSameActsTwiceAreOneValue() {
    val first = ShellSidePaneAsks(onChoosePanel = onChoosePanel)
    val second = ShellSidePaneAsks(onChoosePanel = onChoosePanel)

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  @Test
  fun aDifferentActIsADifferentValue() {
    assertNotEquals(
      ShellSidePaneAsks(onChoosePanel = onChoosePanel),
      ShellSidePaneAsks(onChoosePanel = { _: ShownPanel -> }),
    )
  }
}
