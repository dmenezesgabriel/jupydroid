package com.jupydroid.app.ui.editor

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.ExpandMore
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Which arrow a variable's row draws: pointing down while its children are shown, right while
 * they are not - the same disclosure [TableOfContentsRows] uses for a section.
 *
 * The choice is a value rather than an inline argument so a swap is a failing test, the pin
 * `KernelStatusGlyphTest` is the pattern for.
 */
class DebuggerDisclosureIconTest {
  @Test
  fun anExpandedVariablePointsDown() {
    assertEquals(Icons.Filled.ExpandMore, disclosureIcon(expanded = true))
  }

  @Test
  fun aCollapsedVariablePointsRight() {
    assertEquals(Icons.Filled.ChevronRight, disclosureIcon(expanded = false))
  }
}
