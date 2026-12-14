package com.jupydroid.app.ui.editor

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.Immutable
import androidx.compose.ui.focus.FocusRequester
import com.jupydroid.app.domain.model.EditorSettings

/**
 * What the notebook's cell list draws by: one document, its headings, the preferences its cells
 * draw with, and the two handles the screen hoists for it.
 *
 * [EditorContent] was told twenty-six things - seven values, eighteen acts ([EditorContentAsks])
 * and its frame's modifier - and the seven are one reading (ADR-0239). They are what the list
 * reads, not what it is asked: the document every cell is cut from, the outline whose numbers ride
 * on each heading, and the two objects a caller has to hold because it aims them from outside.
 *
 * **Values only**, so two readings built from one document compare equal and a list whose document
 * has not changed is skipped. The three members that are not plain data - [state], [cellInput] and
 * the two handles - are the screen's own objects, carried as the instances the screen holds, for
 * [EditorCellReading]'s reason: a fresh one per reading would make every reading unequal, which is
 * why none of them has a default.
 *
 * ```
 * EditorContent(reading = EditorContentReading(state = state, cellInput = input, …), asks = …)
 * ```
 */
@Immutable
internal data class EditorContentReading(
  /**
   * The document as it stands, and everything the list reads off it: the cells it windows, the head
   * cell and its mode, the tick of a marked run, breakpoints and diagnostics, the find bar's matches
   * and the banner a refused save draws.
   */
  val state: EditorUiState,
  /**
   * The focused cell's field, which the symbol row types into - the screen's one `remember`ed
   * instance, not a fresh one per cell.
   */
  val cellInput: FocusedCellInput,
  /**
   * The editor preferences every cell draws with - one object rather than the five booleans it used
   * to be split into, because the cells already hold it and the reading they hand their fields
   * carries it whole (see [CellFieldReading]).
   */
  val settings: EditorSettings = EditorSettings(),
  /** `toc:display-numbering` / `toc:display-h1-numbering` - see [MarkdownCell]. */
  val tocNumbering: TocNumbering = TocNumbering(),
  /** Every heading in the notebook, numbered as one document - see [tableOfContentsHeadings]. */
  val tocHeadings: List<TocHeading> = emptyList(),
  /** Hoisted so the table of contents' click-to-jump drives the same list a tap does. */
  val listState: LazyListState,
  /**
   * The one [FocusRequester] the head cell's frame attaches - hoisted for the same reason
   * [listState] is: `enter-command-mode` and the focus-following effect are asked of it from the
   * list and from the screen's `BackHandler`, and a requester a caller cannot reach is one it
   * cannot aim.
   */
  val headFocus: FocusRequester,
)
