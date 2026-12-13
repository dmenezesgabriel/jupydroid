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
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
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
 * The two things a reader sees about a code cell's frame that no JVM test can read: whether the
 * frame is drawn around the line-number gutter, and whether each number stands on the baseline of
 * the line it numbers.
 *
 * Both are pixels. The numbers are drawn on a canvas so they carry no semantics node - deliberately,
 * since a line number must never be selectable with the code (`LineNumberGutterTest` says the same)
 * - and a border's colour is not layout either. `CellEditorBoxTest` reads the frame's edge the same
 * way, by nearest palette colour rather than equality, because an antialiased stroke's edge pixel is
 * a blend of the stroke and what is behind it.
 *
 * **The dark theme is named rather than followed**, because both readings name
 * `DarkEditorPalette`'s colours and the ink threshold a dark background carries: on a light device
 * the composition would take `LightEditorPalette`, whose border is not the colour asserted and
 * whose background is above `INK_LUMINANCE`, so every column would read as ink. `CellEditorBoxTest`
 * pins the same palette assertion the same way.
 *
 * **Only the wrapping-off branch is asserted**, and that is the branch's own history rather than a
 * gap in the test: with wrapping on the gutter is drawn inside the field's own chain
 * (`Modifier.lineNumbers`), so it shares the field's node and cannot be placed wrongly. With
 * wrapping off it is a sibling `GutterOverlay` in the area that holds the field - and a sibling
 * placed outside the bordered, padded node paints over the frame and above the text.
 */
@RunWith(AndroidJUnit4::class)
class CellGutterFrameTest {
  @get:Rule val compose = createComposeRule()

  /**
   * The left border, sampled at mid-height where the rounded corners are not in the way.
   *
   * With the gutter drawn over the frame this pixel is the cell's own background - the frame's
   * left side is simply not there, which is what a reader reports as "the border is gone".
   */
  @Test
  fun theFramesLeftEdgeIsItsBorderWithTheGutterShowingAndWrappingOff() {
    compose.setThemedContent(darkTheme = true) { Cell(wrapEnabled = false) }

    assertEquals(DarkEditorPalette.cellEditorBorder, nearestPaletteColourAtLeftEdge())
  }

  /**
   * Each number's ink ends on the same row as its line's own ink - the baseline, which is where a
   * number reads as belonging to its line.
   *
   * A gutter drawn a padding above the text puts every number one row-band high; that is the
   * second half of the same defect, and it is the same cause: two children of one area starting at
   * different origins.
   */
  @Test
  fun eachNumberSitsOnItsLinesBaselineWithWrappingOff() {
    compose.setThemedContent(darkTheme = true) { Cell(wrapEnabled = false) }

    val pixels = capturedPixels()
    // The frame's own edge carries a few columns at each side; they are not text and are dropped
    // by width rather than by colour, since an antialiased stroke is a blend at any threshold.
    val margin = pixels.width / 20
    val bands = inkColumnBands(pixels).filter { it.first > margin && it.last < pixels.width - margin }
    assertTrue(
      "expected two bands of ink - a number's and the code's - and got $bands",
      bands.size == 2,
    )
    val numberBottom = firstInkRunsBottom(pixels, bands.first())
    val codeBottom = firstInkRunsBottom(pixels, bands.last())

    assertTrue(
      "expected a number and its line to share a baseline; the number's ink ends on row " +
        "$numberBottom and the code's on row $codeBottom, bands $bands",
      abs(numberBottom - codeBottom) <= BASELINE_SLACK_PX,
    )
  }

  /**
   * The columns carrying ink, as `start until end` ranges - the drawn gutter and the drawn code.
   *
   * Read off the image rather than computed from the gutter's dp width, because a band built from
   * dp constants shifts with the font metrics the digits are measured in
   * (`LineNumberGutterTest` records the same reason for reading bounds instead of dp).
   */
  private fun inkColumnBands(pixels: PixelMap): List<IntRange> {
    val inked = (0 until pixels.width).map { x -> columnHasInk(pixels, x) }
    return groupIntoBands(inked)
  }

  private fun columnHasInk(pixels: PixelMap, x: Int): Boolean =
    (0 until pixels.height).any { y -> luminance(pixels[x, y]) > INK_LUMINANCE }

  /** Copied x-columns grouped into `start until end` ranges, a short gap joining neighbours. */
  private fun groupIntoBands(inked: List<Boolean>): List<IntRange> {
    val bands = mutableListOf<IntRange>()
    var start = -1
    var gap = 0
    inked.forEachIndexed { x, hasInk ->
      when {
        hasInk && start < 0 -> {
          start = x
          gap = 0
        }
        hasInk -> gap = 0
        start >= 0 && ++gap > COLUMN_GAP_PX -> {
          bands += start until x - gap + 1
          start = -1
        }
      }
    }
    if (start >= 0) bands += start until inked.size
    return bands
  }

  /** The bottom row of the first band of ink rows, scanning down - one text line, whichever columns. */
  private fun firstInkRunsBottom(pixels: PixelMap, band: IntRange): Int {
    var bottom = -1
    for (y in 0 until pixels.height) {
      val inked = band.any { x -> luminance(pixels[x, y]) > INK_LUMINANCE }
      if (!inked && bottom >= 0) return bottom
      if (inked) bottom = y
    }
    return bottom
  }

  private fun luminance(colour: Color): Float = 0.2126f * colour.red + 0.7152f * colour.green + 0.0722f * colour.blue

  /** The edge of the box, sampled at mid-height where the rounded corners are not in the way. */
  private fun nearestPaletteColourAtLeftEdge(): Color {
    val pixels = capturedPixels()
    val sampled = pixels[0, pixels.height / 2]
    return CANDIDATES.minByOrNull { channelDistance(it, sampled) }!!
  }

  /** The cell's pixels, one traversal per step - the repo's one-dot rule, and no faster either way. */
  private fun capturedPixels(): PixelMap {
    val cell = compose.onNodeWithTag(BOX)
    val captured = cell.captureToImage()
    return captured.toPixelMap()
  }

  private fun channelDistance(a: Color, b: Color): Float =
    abs(a.red - b.red) + abs(a.green - b.green) + abs(a.blue - b.blue)

  @Composable
  private fun Cell(wrapEnabled: Boolean) {
    Box(Modifier.width(FIELD_WIDTH).testTag(BOX)) {
      CodeCellField(
        state = rememberTextFieldState(CODE),
        asks = CellFieldAsks(onSourceEdited = {}),
        reading = CodeFieldReading(settings = EditorSettings(codeWrapEnabled = wrapEnabled)),
        modifier = Modifier.fillMaxWidth().cellEditorBox(editing = false),
      )
    }
  }

  private companion object {
    const val BOX = "cell-gutter-frame"
    const val CODE = "wwwwwwww"

    val FIELD_WIDTH = 320.dp

    /** Antialiasing moves an ink row by one or two; the defect moves it by a padding, ~11 px. */
    const val BASELINE_SLACK_PX = 2
    const val INK_LUMINANCE = 0.25f

    /** Columns of emptiness wide enough to separate the number from the code. */
    const val COLUMN_GAP_PX = 6

    val CANDIDATES = listOf(
      DarkEditorPalette.cellEditorBorder,
      DarkEditorPalette.cellBackground,
      DarkEditorPalette.stripeSelected,
    )
  }
}
