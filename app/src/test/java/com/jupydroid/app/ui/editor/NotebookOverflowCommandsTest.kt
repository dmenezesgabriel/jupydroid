package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.model.CellKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What the notebook's overflow asks of a document is one value when a caller reads it twice.
 *
 * [NotebookActionsMenu] was told twelve things - the four it draws with and the eight acts on a
 * notebook's View and File commands - and now takes one value built from the acts its caller
 * already holds (ADR-0240's rule; [NotebookKernelCommands] is built the same way for the bottom
 * bar). Compose decides whether to skip the menu by comparing that value, so the value has to
 * compare equal across a recomposition or the menu is reached every time its bar is.
 *
 * ```
 * assertEquals(NotebookOverflowCommands(onExportAs = exportAs, …), …)
 * ```
 */
class NotebookOverflowCommandsTest {
  @Test
  fun theSameOverflowActsTwiceAreOneValue() {
    val first = overflowCommands()
    val second = overflowCommands()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** A document offering no heading and no export picker is still one value. */
  @Test
  fun anEmptyOverflowIsOneValueEveryTime() {
    assertEquals(NotebookOverflowCommands(), NotebookOverflowCommands())
  }

  /** A Space that answered with different formats is a different thing to draw. */
  @Test
  fun anExportStateThatMovedIsAnotherValue() {
    val offered = ExportState(offered = emptyList())
    val loading = ExportState(loadingFormats = true)

    assertNotEquals(
      NotebookOverflowCommands(exportState = offered),
      NotebookOverflowCommands(exportState = loading),
    )
  }

  /** The cell type the bar had no room for is read from the same value the row's act comes from. */
  @Test
  fun theCellTypeInTheMenuIsInTheOneValue() {
    assertNotEquals(
      NotebookOverflowCommands(cellTypeInMenu = CellKind.CODE),
      NotebookOverflowCommands(cellTypeInMenu = null),
    )
  }

  /**
   * The failure mode, pinned: an act the caller builds while composing is a new lambda at every
   * recomposition, so the value compares unequal and the menu is reached. Every caller in `main`
   * passes an act it was handed rather than one it builds.
   */
  @Test
  fun anActBuiltOnTheSpotIsNotTheSameValue() {
    val exported = mutableListOf<String>()
    fun commands() = NotebookOverflowCommands(onExportAs = { exported += it })

    assertNotEquals(commands(), commands())
  }

  /** The eight acts and four readings one caller holds, rebuilt at each call. */
  private fun overflowCommands() = NotebookOverflowCommands(
    exportState = ExportState(),
    onExportPickerOpened = pickerOpened,
    onExportPickerDismissed = pickerDismissed,
    onExportAs = exportAs,
    onSetAllHeadingsCollapsed = setAllHeadingsCollapsed,
    tableOfContentsHeadings = emptyList(),
    onTableOfContentsHeadingSelected = headingSelected,
    tocNumbering = TocNumbering(),
    onShowTableOfContentsPanel = null,
    onShowDebuggerPanel = null,
    cellTypeInMenu = null,
    onChangeCellKind = cellKindChanged,
  )

  private val pickerOpened: () -> Unit = { }
  private val pickerDismissed: () -> Unit = { }
  private val exportAs: (String) -> Unit = { }
  private val setAllHeadingsCollapsed: (Boolean) -> Unit = { }
  private val headingSelected: (String) -> Unit = { }
  private val cellKindChanged: (CellKind) -> Unit = { }
}
