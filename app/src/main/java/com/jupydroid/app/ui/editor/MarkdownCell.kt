package com.jupydroid.app.ui.editor

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import com.jupydroid.app.markdown.MarkdownDocument
import com.jupydroid.app.markdown.withHeadingNumbered

/** Named so a flow can tell the rendered cell apart from the field that edits it. */
internal const val RENDERED_MARKDOWN = "Rendered markdown"

/**
 * A markdown cell, either rendered or being written.
 *
 * Rendered is the resting state, which is Jupyter's: a markdown cell shows its output, and you
 * go to the source to change it (`MarkdownCell._rendered` and `showEditor()` in
 * `packages/cells/src/widget.ts`). Tapping the rendered text opens the editor; running the cell
 * renders it again, which is what running a markdown cell means in Jupyter too.
 *
 * **Which of the two it is arrives in the [MarkdownCellReading] and is not remembered here**, for
 * a reason a screenshot found: a *range* run has to be able to close the editor
 * (`Private.runCells` renders every markdown cell it is handed), and a flag only this composable
 * could see left an open editor open through a Run All. It is [EditorUiState.markdownBeingEdited]
 * now - see [MarkdownEditing].
 *
 * **The heading's caret is not here.** Where it sits is a frame around this cell rather than part
 * of it, so that frame is [HeadingFoldRow]'s and this composable draws one body or the other. The
 * two were one function until the cell's reading took the values it reads: a cell is prose or the
 * field that writes it, while a heading's caret is chrome the caller draws around either.
 *
 * ```
 * MarkdownCell(state, MarkdownCellReading(source, rendered = state.isMarkdownRendered(cell.id)), onEditRequested, …)
 * ```
 */
@Composable
internal fun MarkdownCell(
  state: TextFieldState,
  reading: MarkdownCellReading,
  onEditRequested: () -> Unit,
  onSourceEdited: (String) -> Unit,
  /** Null where no symbol row is on screen, which is every test that drives a cell alone. */
  input: FocusedCellInput? = null,
) {
  val frame = reading.frame
  if (!reading.rendered) {
    MarkdownCellField(
      state = state,
      asks = CellFieldAsks(onSourceEdited = onSourceEdited),
      modifier = frame,
      input = input,
      reading = reading.field,
    )
    return
  }
  val source = reading.source
  val blocks = remember(source, reading.headingPrefix) {
    MarkdownDocument.parse(source).withHeadingNumbered(reading.headingPrefix)
  }
  val openEditor = frame.renderedMarkdown(onEditRequested)

  // Empty markdown renders to nothing at all, which would leave a row with no way back into it.
  if (blocks.isEmpty()) {
    Text(
      text = MARKDOWN_PLACEHOLDER,
      style = MaterialTheme.typography.bodyMedium,
      fontStyle = FontStyle.Italic,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = openEditor,
    )
    return
  }
  RichText(blocks = blocks, modifier = openEditor)
}

/**
 * The rendered cell's one tappable: as wide as the row, asking for the editor by its own action
 * name, and named so a flow can tell it apart from the field that writes it.
 *
 * A modifier rather than three chained calls at the call site, so what a rendered cell *is* reads
 * as one word - and so the chain does not grow past what the repository's one-link rule allows.
 */
private fun Modifier.renderedMarkdown(onEditRequested: () -> Unit): Modifier {
  val tappable = fillMaxWidth().clickable(onClickLabel = "Edit markdown") { onEditRequested() }
  return tappable.semantics { contentDescription = RENDERED_MARKDOWN }
}
