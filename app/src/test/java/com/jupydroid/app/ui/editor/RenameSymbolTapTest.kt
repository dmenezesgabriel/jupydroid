package com.jupydroid.app.ui.editor

import androidx.compose.ui.text.TextRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Which of the two routes a rename press takes, decided by the frozen caret alone.
 *
 * The caret is the ask's position, so an identifier under it opens the dialog on that text; a
 * caret on a literal or whitespace is the reference's `resolveRenameLocation` null - a forwarded
 * tap that surfaces "No result." rather than a dialog whose confirm could only fail. The pair is
 * what makes each case assertable: a miss that reported itself as an identifier, or the reverse,
 * fails here.
 */
class RenameSymbolTapTest {
  @Test
  fun aCaretInsideAnIdentifier_opensTheDialogOnIt() {
    val text = CellEditorText("total = sum(items)", TextRange(10))
    var opened: CellEditorText? = null
    var missed: CellEditorText? = null

    renameSymbolTapped(text = text, onIdentifier = { opened = it }, onMiss = { missed = it })

    assertEquals(text, opened)
    assertNull("a hit is not also a miss", missed)
  }

  /** A caret at a word's edge is still on the word - `fo|o` and `foo|` both rename `foo`. */
  @Test
  fun aCaretAtTheEndOfAnIdentifier_opensTheDialog() {
    val text = CellEditorText("total = 1", TextRange(5))
    var opened: CellEditorText? = null

    renameSymbolTapped(text = text, onIdentifier = { opened = it }, onMiss = { error("expected a hit") })

    assertEquals(text, opened)
  }

  @Test
  fun aCaretOnNoWord_isAMiss() {
    val text = CellEditorText("x = 1", TextRange(4))
    var missed: CellEditorText? = null

    renameSymbolTapped(text = text, onIdentifier = { error("expected a miss") }, onMiss = { missed = it })

    assertEquals(text, missed)
  }
}
