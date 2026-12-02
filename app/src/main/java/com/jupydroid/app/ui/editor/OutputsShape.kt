package com.jupydroid.app.ui.editor

/**
 * How a cell's outputs are drawn: folded away, bounded by a scrolling box, or whole.
 *
 * The two toggles - `notebook:toggle-output-hidden` and `notebook:toggle-output-scrolling` - are
 * independent in the model, but only three of their four combinations mean anything, so the
 * choice is made once here rather than by a `when` with a fallback arm at the drawing site.
 */
internal enum class OutputsShape {
  /** The outputs exist and are folded away behind [CollapsedCell]. */
  COLLAPSED,

  /** Drawn in the height-bounded box `notebook:enable-output-scrolling` asks for. */
  SCROLLED,

  /** Neither toggle: drawn whole. */
  WHOLE,
}

/**
 * The shape a cell's output area takes. **Collapsed beats scrolled**: with the outputs folded
 * there is no height to bound, which is the order the drawing has always taken.
 *
 * ```
 * when (outputsShapeOf(cell.outputsHidden, cell.outputsScrolled)) { … }
 * ```
 */
internal fun outputsShapeOf(hidden: Boolean, scrolled: Boolean): OutputsShape = when (hidden) {
  true -> OutputsShape.COLLAPSED
  false -> OutputsShape.SCROLLED.takeIf { scrolled } ?: OutputsShape.WHOLE
}
