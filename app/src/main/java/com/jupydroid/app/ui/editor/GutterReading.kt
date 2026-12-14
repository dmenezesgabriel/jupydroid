package com.jupydroid.app.ui.editor

import androidx.compose.runtime.Immutable
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.Dp
import com.jupydroid.app.domain.model.Breakpoint

/**
 * What a cell's line-number gutter is told: the field's text and its latest layout, the style and
 * the width the numbers are measured in, the breakpoints the debugger set, the diagnostics the
 * language server published, and the line the kernel is paused on.
 *
 * One value rather than seven parameters, on [CellHeaderState]'s rule (ADR-0239). A gutter reaches
 * the screen two ways - folded into the field's own modifier chain ([Modifier.lineNumbers]) and as
 * the sibling box that stays put while the code scrolls ([GutterOverlay]) - and each door was told
 * the same seven values separately, so the two could describe different gutters. That is not
 * hypothetical: the sibling had to be introduced precisely because a chain of modifiers shares one
 * placement, and the frame test it left behind still pins where both origins start.
 *
 * **Values only**: both surfaces keep their acts as parameters, because a holder carrying lambdas
 * built at each call site would compare unequal and defeat the skipping this type exists to keep.
 * One reading is built by the caller and handed to both doors, so they cannot disagree.
 *
 * ```
 * GutterOverlay(GutterReading(text = state.text, layout = layout, style = numberStyle, width = gutter))
 * ```
 */
@Immutable
internal data class GutterReading(
  /** The field's source, which decides how many lines the gutter numbers. */
  val text: CharSequence,
  /** The field's latest [TextLayoutResult], or null before it has laid out once. */
  val layout: TextLayoutResult?,
  /** The style the numbers are measured and drawn in - [codeSourceStyle] in [EditorPalette.lineNumber]'s colour. */
  val style: TextStyle,
  /**
   * From [gutterWidth], because the completion popup anchors against the same edge and the two
   * must not disagree. **Zero is the gutter turned off** - `notebook:toggle-all-cell-line-numbers`.
   */
  val width: Dp,
  /** Breakpoints set on this cell, by line - see [NotebookDebugger]. Code cells only. */
  val breakpoints: List<Breakpoint> = emptyList(),
  /** The language server's diagnostics on this cell, by line - see [NotebookDiagnostics]. */
  val diagnostics: List<CellDiagnostic> = emptyList(),
  /**
   * Where the kernel is paused, one-based, or null while nothing is - see
   * [EditorPalette.debugStoppedLine]. Drawn full width, **before** the numbers and dots, so those
   * stay legible over the wash.
   */
  val stoppedLine: Int? = null,
)
