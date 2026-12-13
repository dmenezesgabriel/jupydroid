package com.jupydroid.app.ui.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.domain.model.Breakpoint
import com.jupydroid.app.domain.model.EditorSettings
import com.jupydroid.app.theme.DarkEditorPalette
import com.jupydroid.app.ui.setThemedContent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import kotlin.math.abs

/**
 * An armed line's breakpoint dot is drawn in the gutter, and a line without one carries nothing -
 * the ink `BreakpointGutterTapTest` cannot read, because it asserts what a tap *reports* and the
 * dot it toggles on is painted on the same canvas as the numbers, which carries no semantics node
 * on purpose (`LineNumberGutterTest`: a line number must never be selectable with the code).
 *
 * **The wrapping-off branch is the one asserted**, for the reason `CellGutterFrameTest` gives for
 * reading its frame there: with wrapping on, the gutter is drawn inside the field's own chain
 * (`Modifier.lineNumbers`), while with wrapping off it is the sibling `GutterOverlay` - a second
 * door into the same drawing, told its values separately until both began taking one
 * [GutterReading]. A dot that reaches one door and not the other is exactly the regression.
 *
 * **The verified colour is named rather than followed**, because it is the palette's only red and
 * the unverified dot (`0xFF848484`) is within one step of the line numbers' own grey
 * (`0xFF858889`): a dot read by that colour could not be told from a digit. `CellGutterFrameTest`
 * pins its palette assertion the same way and for the same reason - on a light device the
 * composition would take `LightEditorPalette`, which names neither colour.
 */
@RunWith(AndroidJUnit4::class)
class GutterBreakpointMarkTest {
  @get:Rule val compose = createComposeRule()

  /** The armed line's dot, in the column the numbers are right-aligned against. */
  @Test
  fun anArmedLinesBreakpointColumnCarriesItsDot() {
    compose.setThemedContent(darkTheme = true) { Cell(listOf(Breakpoint(line = 1, verified = true))) }

    val dotPixels = dotPixels(capturedPixels(), gutterWidthPx())

    assertTrue(
      "expected the armed line's dot in the gutter and found no pixel of " +
        "${DarkEditorPalette.breakpointVerified}, got $dotPixels",
      dotPixels > 0,
    )
  }

  /** Nothing armed, nothing to mark: the same gutter, the same column, no dot. */
  @Test
  fun aCellWithNoBreakpointsCarriesNoDot() {
    compose.setThemedContent(darkTheme = true) { Cell(emptyList()) }

    val dotPixels = dotPixels(capturedPixels(), gutterWidthPx())

    assertEquals("expected no dot in the gutter and found $dotPixels", 0, dotPixels)
  }

  /** How many of the gutter's own columns carry the dot's colour, over the whole box's height. */
  private fun dotPixels(pixels: PixelMap, gutterWidthPx: Int): Int {
    val columns = 0 until gutterWidthPx
    val rows = 0 until pixels.height
    return columns.sumOf { x -> rows.count { y -> isDot(pixels[x, y]) } }
  }

  /** A solid fill's centre is the palette colour itself; only an antialiased edge departs from it. */
  private fun isDot(colour: Color): Boolean = channelDistance(colour) <= DOT_SLACK

  private fun channelDistance(colour: Color): Float {
    val dot = DarkEditorPalette.breakpointVerified
    return abs(colour.red - dot.red) + abs(colour.green - dot.green) + abs(colour.blue - dot.blue)
  }

  /**
   * Where the code starts, counted from the box's own left edge - read off the bounds rather than
   * computed from the gutter's dp width, which is measured in the cell's font
   * (`LineNumberGutterTest` records the same reason).
   */
  private fun gutterWidthPx(): Int {
    val boxBounds = boundsOf(compose.onNodeWithTag(BOX))
    val textBounds = boundsOf(compose.onNodeWithText(FIRST_LINE, substring = true))
    val gutter = textBounds.left - boxBounds.left
    return with(compose.density) { gutter.roundToPx() }
  }

  private fun boundsOf(node: SemanticsNodeInteraction): DpRect = node.getUnclippedBoundsInRoot()

  /** The box's pixels, one traversal per step - the repo's one-dot rule, and no faster either way. */
  private fun capturedPixels(): PixelMap {
    val cell = compose.onNodeWithTag(BOX)
    val captured = cell.captureToImage()
    return captured.toPixelMap()
  }

  @Composable
  private fun Cell(breakpoints: List<Breakpoint>) {
    Box(Modifier.width(FIELD_WIDTH).testTag(BOX)) {
      CodeCellField(
        state = rememberTextFieldState(FIRST_LINE),
        asks = CellFieldAsks(onSourceEdited = {}),
        reading = CodeFieldReading(
          settings = EditorSettings(codeWrapEnabled = false),
          breakpoints = breakpoints,
        ),
        modifier = Modifier.fillMaxWidth(),
      )
    }
  }

  private companion object {
    const val BOX = "gutter-breakpoint-mark"
    const val FIRST_LINE = "x = 1"

    val FIELD_WIDTH = 320.dp

    /** Summed channel distance, against a fill whose centre is exact and whose edge is a blend. */
    const val DOT_SLACK = 0.1f
  }
}
