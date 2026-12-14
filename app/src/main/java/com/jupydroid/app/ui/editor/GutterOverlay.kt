package com.jupydroid.app.ui.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.jupydroid.app.theme.EditorPalette
import com.jupydroid.app.theme.editorPalette

/**
 * The gutter drawn as its own fixed sibling rather than folded into the field's modifier chain -
 * 5. Once a code cell can scroll horizontally, a gutter reached by chaining
 * `Modifier.horizontalScroll` into the same chain [lineNumbers] uses scrolled away with the code
 * instead of staying beside it - measured on a real device, not assumed
 * (captured before this existed: the
 * translation a scroll modifier applies to its own placement reaches every draw call in the same
 * chain, including ones textually declared before it). A sibling `Box`, outside the scrolled
 * field's own layout entirely, cannot inherit that translation - it draws and hit-tests
 * identically to [lineNumbers], sharing every helper it uses rather than keeping its own copy, and
 * paints [EditorPalette.cellBackground] behind the numbers so scrolled code cannot show through
 * under them.
 *
 * @param reading what the gutter is told - the same [GutterReading] the field's own [lineNumbers]
 *   chain takes, so the two branches cannot be told different things.
 * @param modifier positions this within the caller's own `Box`. Not
 *   [androidx.compose.foundation.layout.BoxScope.matchParentSize]: that fills the *whole* field,
 *   not just the gutter's own column - height alone comes from the reading's layout, width from
 *   the reading's width.
 */
@Composable
internal fun GutterOverlay(
  reading: GutterReading,
  onGutterTap: (line: Int) -> Unit = {},
  onGutterLongPress: (line: Int) -> Unit = {},
  modifier: Modifier = Modifier,
) {
  if (reading.width <= 0.dp) return
  val metrics = rememberGutterMetrics(reading)
  val layout = reading.layout
  val heightDp = with(LocalDensity.current) { (layout?.size?.height ?: 0).toDp() }
  Box(
    modifier
      .width(reading.width)
      .height(heightDp)
      .background(editorPalette.cellBackground)
      .gutterGestures(metrics, reading, onGutterTap, onGutterLongPress)
      .gutterDrawing(metrics, reading, editorPalette)
      .diagnosticSemantics(reading.diagnostics),
  )
}
