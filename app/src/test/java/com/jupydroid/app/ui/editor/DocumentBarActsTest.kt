package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.model.CellKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What the notebook's document bar is asked to do is one value when a caller asks the same thing
 * twice.
 *
 * [EditorTopBar] took the twelve acts as twelve parameters beside its nine readings; they now
 * travel as one value built from acts `EditorTopBars` already holds (ADR-0240), and Compose
 * compares it to decide the skip - so it has to compare equal across a recomposition.
 *
 * ```
 * DocumentBarActs(onUndo = undo, onRedo = redo, onFind = find)
 * ```
 */
class DocumentBarActsTest {
  @Test
  fun theSameActsTwiceAreOneValue() {
    val first = documentBarActs()
    val second = documentBarActs()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /**
   * A notebook with no side area is the common case on a compact window - [EditorScreen] hands
   * `null` for both panels - and the defaults have to be one value on both sides.
   */
  @Test
  fun aPanelNobodyOffersIsTheSameValueEveryTime() {
    val first = documentBarActs()
    val second = documentBarActs()

    assertEquals(null, first.onShowTableOfContentsPanel)
    assertEquals(null, second.onShowTableOfContentsPanel)
    assertEquals(first, second)
  }

  /**
   * And an offered panel is **not** the default: the presence of that act is what puts the table of
   * contents button and the debugger's row on screen, which is why the caller keys its `remember`
   * on it rather than hiding a nullability flip inside the value.
   */
  @Test
  fun anOfferedPanelIsAnotherValueThanNone() {
    assertNotEquals(documentBarActs(), documentBarActs(onShowTableOfContentsPanel = showPanel))
  }

  /**
   * The failure mode, pinned: an act the caller builds while composing is a new lambda at every
   * recomposition, so the value compares unequal and the bar is reached with its notebook.
   */
  @Test
  fun anActBuiltOnTheSpotIsNotTheSameValue() {
    var found = 0
    fun acts() = documentBarActs(onFind = { found++ })

    assertNotEquals(acts(), acts())
  }

  /** The twelve acts the document's bar takes, rebuilt from the same references at each call. */
  private fun documentBarActs(onShowTableOfContentsPanel: (() -> Unit)? = null, onFind: () -> Unit = find) =
    DocumentBarActs(
      onUndo = undo,
      onRedo = redo,
      onChangeCellKind = changeCellKind,
      onSetAllHeadingsCollapsed = setAllHeadingsCollapsed,
      onTableOfContentsHeadingSelected = headingSelected,
      onShowTableOfContentsPanel = onShowTableOfContentsPanel,
      onShowDebuggerPanel = null,
      onFind = onFind,
      onExportPickerOpened = exportPickerOpened,
      onExportPickerDismissed = exportPickerDismissed,
      onExportAs = exportAs,
      onGoToFolder = goToFolder,
    )

  private val undo: () -> Unit = { }
  private val redo: () -> Unit = { }
  private val changeCellKind: (CellKind) -> Unit = { }
  private val setAllHeadingsCollapsed: (Boolean) -> Unit = { }
  private val headingSelected: (String) -> Unit = { }
  private val showPanel: () -> Unit = { }
  private val find: () -> Unit = { }
  private val exportPickerOpened: () -> Unit = { }
  private val exportPickerDismissed: () -> Unit = { }
  private val exportAs: (String) -> Unit = { }
  private val goToFolder: (String) -> Unit = { }
}
