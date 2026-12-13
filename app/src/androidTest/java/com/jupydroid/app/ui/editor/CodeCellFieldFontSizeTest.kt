package com.jupydroid.app.ui.editor

import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.domain.model.EditorSettings
import com.jupydroid.app.ui.setThemedContent
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * `codeFontSizeSp` has to actually resize what is drawn, not merely
 * compile - the same claim [com.jupydroid.app.TerminalCanvasTest.aLargerTextStyleMeasuresAWiderCell]
 * measures for the terminal's own field. `onLayoutMeasured` is [CodeCellField]'s own hook for
 * exactly this - `FileEditorScreen` already reads it to scroll a search match into view.
 */
@RunWith(AndroidJUnit4::class)
class CodeCellFieldFontSizeTest {
  @get:Rule val compose = createComposeRule()

  @Test
  fun aLargerCodeFontSizeMeasuresAWiderLine() {
    var smallLayout: TextLayoutResult? = null
    var largeLayout: TextLayoutResult? = null

    compose.setThemedContent {
      FieldAt(10) { smallLayout = it }
      FieldAt(30) { largeLayout = it }
    }
    compose.waitForIdle()

    val small = requireNotNull(smallLayout) { "the 10sp onLayoutMeasured was never called" }
    val large = requireNotNull(largeLayout) { "the 30sp onLayoutMeasured was never called" }
    val smallWidth = small.getLineRight(0)
    val largeWidth = large.getLineRight(0)
    assertTrue("a 30sp line $largeWidth should be wider than a 10sp line $smallWidth", largeWidth > smallWidth)
  }

  /** The field at one code font size, handing the layout it measured back to the test. */
  @Composable
  private fun FieldAt(codeFontSizeSp: Int, onLayoutMeasured: (TextLayoutResult) -> Unit) {
    CodeCellField(
      state = rememberTextFieldState(CODE),
      asks = CellFieldAsks(onSourceEdited = {}, onLayoutMeasured = onLayoutMeasured),
      reading = CodeFieldReading(settings = EditorSettings(codeFontSizeSp = codeFontSizeSp)),
    )
  }

  private companion object {
    const val CODE = "import numpy"
  }
}
