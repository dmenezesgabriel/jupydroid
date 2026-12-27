package com.jupydroid.app.ui.editor

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

/**
 * The notebook's heading list, remembered in its two halves: an output chunk replaces `outputs`
 * but not `cells`, and re-parsing every markdown cell on each streamed chunk made a runaway print
 * parse the whole document's markdown once per chunk. `outputTocHeadings` is cheap per chunk
 * because an output that is not HTML or markdown throws away its mime bundle before rendering.
 */
@Composable
internal fun rememberTocHeadings(state: EditorUiState, includeOutput: Boolean): List<TocHeading> {
  val markdown = remember(state.cells) { state.markdownTocHeadings() }
  val outputs = remember(state.cells, state.outputs, includeOutput) { state.outputTocHeadings(includeOutput) }
  return remember(state.cells, markdown, outputs) { mergeTocHeadings(state.cells, markdown, outputs) }
}
