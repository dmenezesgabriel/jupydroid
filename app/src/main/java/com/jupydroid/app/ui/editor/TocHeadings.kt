package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.model.Cell
import com.jupydroid.app.domain.model.CellKind
import com.jupydroid.app.domain.model.CellOutput
import com.jupydroid.app.domain.model.MimeBundle
import com.jupydroid.app.markdown.MarkdownDocument
import com.jupydroid.app.richtext.RichBlock
import com.jupydroid.app.richtext.plainText
import kotlinx.serialization.json.JsonPrimitive

/**
 * One entry in the table of contents: the cell it maps to, the heading's level and its text.
 *
 * `INotebookHeading` carries the same three, plus a `cellRef` to the widget in place of an id
 * (`packages/notebook/src/toc.ts:60-80`). Flat rather than nested - the reference's own tree is
 * built from a flat list at render time (`packages/toc/src/toctree.tsx:57-102`), the same rule
 * `app/src/main/java/com/jupydroid/app/ui/editor/CellHeadings.kt` states for this app.
 */
data class TocHeading(
  /** The cell to jump to. Not unique: a code cell can print several headings. */
  val cellId: String,
  val level: Int,
  val text: String,
  /**
   * What identifies this entry - to fold by, and to tell two headings of one cell apart. The cell's
   * id for a heading written in a cell's source, and the cell plus where it was printed for one
   * found in an output, which is `INotebookHeading.outputIndex`'s job there
   * (`packages/notebook/src/toc.ts:60-80`).
   */
  val key: String = cellId,
)

/**
 * `NotebookToCModel.getHeadings()` (`packages/notebook/src/toc.ts:245-322`): every cell in order,
 * a markdown cell's own heading and - while [includeOutput] - the ones a code cell printed.
 *
 * **The list is unfiltered**: `filterHeadings` drops `level > maximalDepth` (schema default 4) and
 * headings marked `jp-toc-ignore`/`tocSkip` (`packages/toc/src/utils/common.ts:44-60,104-106`), and
 * neither bound exists here - `docs/architecture.md` §11's `GAP-043` records it.
 */
fun EditorUiState.tableOfContentsHeadings(includeOutput: Boolean = true): List<TocHeading> =
  mergeTocHeadings(cells, markdownTocHeadings(), outputTocHeadings(includeOutput))

/** A markdown cell's own heading, or null when it heads nothing. */
private fun markdownEntryOf(cell: Cell): TocHeading? {
  val heading = MarkdownDocument.heading(cell.source) ?: return null
  val inlines = heading.inlines
  return TocHeading(cell.id, heading.level, inlines.plainText())
}

/**
 * The headings written in markdown cells, by cell id. Parsed from the sources alone, so a screen
 * can remember it across an output update or a keystroke in another cell.
 */
fun EditorUiState.markdownTocHeadings(): Map<String, TocHeading> {
  val headings = mutableMapOf<String, TocHeading>()
  for (cell in cells) {
    if (cell.kind == CellKind.MARKDOWN) addMarkdownHeading(cell, headings)
  }
  return headings
}

private fun addMarkdownHeading(cell: Cell, headings: MutableMap<String, TocHeading>) {
  val heading = markdownEntryOf(cell) ?: return
  headings[cell.id] = heading
}

/** The headings a code cell printed, by cell id - see [outputHeadingsOf]. */
fun EditorUiState.outputTocHeadings(includeOutput: Boolean = true): Map<String, List<TocHeading>> {
  val headings = mutableMapOf<String, List<TocHeading>>()
  if (!includeOutput) return headings
  for (cell in cells) {
    if (cell.kind == CellKind.CODE) addOutputHeadings(cell.id, headings)
  }
  return headings
}

private fun EditorUiState.addOutputHeadings(cellId: String, headings: MutableMap<String, List<TocHeading>>) {
  val printed = outputHeadingsOf(cellId)
  if (printed.isEmpty()) return
  headings[cellId] = printed
}

/** The document's headings in cell order, from the two halves above. */
fun mergeTocHeadings(
  cells: List<Cell>,
  markdown: Map<String, TocHeading>,
  outputs: Map<String, List<TocHeading>>,
): List<TocHeading> {
  val entries = mutableListOf<TocHeading>()
  for (cell in cells) {
    val heading = markdown[cell.id]
    if (heading != null) entries += heading
    val printed = outputs[cell.id]
    if (printed != null) entries += printed
  }
  return entries
}

/**
 * The headings a code cell **printed** - `toc:display-outputs-numbering`'s half of the list.
 *
 * `CodeCell.getHeadings` walks the cell's outputs and reads the HTML or Markdown ones for
 * `<h1>`-`<h6>` (`packages/cells/src/widget.ts:1312-1370`, over `getHTMLHeadings`). Ours reads
 * whatever [CellOutput.render] made of the output instead, which narrows it to the mime types this
 * app actually draws: an entry then always points at something that is on screen, and an output
 * that falls back to plain text has no heading to offer.
 */
internal fun EditorUiState.outputHeadingsOf(cellId: String, includeOutput: Boolean = true): List<TocHeading> {
  if (!includeOutput) return emptyList()
  val headings = mutableListOf<TocHeading>()
  val cellOutputs = outputs[cellId].orEmpty()
  for (at in cellOutputs.indices) {
    addOutputHeadingsOf(cellOutputs[at], cellId, at, headings)
  }
  return headings
}

private fun addOutputHeadingsOf(
  output: CellOutput,
  cellId: String,
  at: Int,
  headings: MutableList<TocHeading>,
) {
  val document = output.headingDocument() ?: return
  val blocks = document.blocks
  var n = 0
  for (block in blocks) {
    if (block !is RichBlock.Heading) continue
    val inlines = block.inlines
    headings += TocHeading(cellId, block.level, inlines.plainText(), key = "$cellId#$at.$n")
    n++
  }
}

/**
 * The rendered document an output can print headings from, or null. Only a text/html or
 * text/markdown payload renders as one; asking [render] for every other output decoded every
 * image's base64 at open and parsed every stream's SGR just to find no headings.
 */
private fun CellOutput.headingDocument(): RenderedOutput.Document? {
  val bundle = when (this) {
    is CellOutput.ExecuteResult -> mimeBundle
    is CellOutput.DisplayData -> mimeBundle
    is CellOutput.Stream -> return null
    is CellOutput.Error -> return null
    is CellOutput.ClearOutput -> return null
    is CellOutput.DisplayUpdate -> return null
  }
  if (!bundle.hasDocumentPayload()) return null
  return render() as? RenderedOutput.Document
}

private fun MimeBundle.hasDocumentPayload(): Boolean {
  for (mime in listOf("text/html", "text/markdown")) {
    val payload = get(mime) as? JsonPrimitive
    if (payload?.isString == true) return true
  }
  return false
}
