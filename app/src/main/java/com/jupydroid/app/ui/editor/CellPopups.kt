package com.jupydroid.app.ui.editor

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.IntRect

/**
 * The four popups a cell emits over its own text: the completion list, a finding's detail card,
 * the hover card and the signature-help card.
 *
 * They are emitted inside the field's `decorator` because a `Popup` anchors on the layout node
 * it is emitted under, and here that node's origin IS the text's own - inside every padding the
 * caller's modifier adds (`cellEditorBox`), inside the gutter's start padding and inside
 * `horizontalScroll`. A caret or line rect in `TextLayoutResult` coordinates then needs nothing
 * added and nothing subtracted. Emitted beside the field they anchored on the padded Box
 * instead, and the card's top sat one padding inside the line it described - `PopupAnchorAsserts`
 * reads the same bounds on screen.
 *
 * [reading] is one value rather than nine parameters (ADR-0239); the three things a card can be
 * told to do stay parameters, because a holder carrying them would compare unequal and defeat the
 * skipping the reading keeps.
 */
@Composable
internal fun CellPopups(
  state: TextFieldState,
  reading: CellPopupReading,
  onSettled: (String) -> Unit,
  onDetailDismissed: () -> Unit,
  onHoverDismissed: () -> Unit,
) {
  // Unpacked once: each is read more than once below, and `reading.x.y` would be a second link.
  val layout = reading.layout
  val gutter = reading.gutter
  val diagnostics = reading.diagnostics
  val detailLine = reading.detailLine
  val completions = reading.completions
  val settled = reading.settled
  val hover = reading.hover
  val signatureHelp = reading.signatureHelp
  val offered = completions?.takeIf { it.query.code != settled }
  if (offered != null && layout != null) {
    CompletionPopup(
      completions = offered,
      caret = caretRect(layout, offered.query.cursorOffset),
      onPick = { match ->
        applyCompletion(state, offered, match)
        onSettled(state.text.toString())
      },
      onDismiss = { onSettled(offered.query.code) },
    )
  }
  val gutterPx = with(LocalDensity.current) { gutter.roundToPx() }
  val detail = detailLine?.let { line ->
    diagnostics.filter { it.line == line }.takeIf { it.isNotEmpty() }?.let { line to it }
  }
  val anchor = detail?.let { (line, _) ->
    layout?.let { diagnosticLineRect(it, logicalLineStarts(state.text), line, gutterPx) }
  }
  if (detail != null && anchor != null) {
    DiagnosticDetailPopup(detail.second, anchor, onDetailDismissed)
  }
  if (hover != null && layout != null) {
    HoverPopup(
      hover = hover,
      caret = caretRect(layout, state.selection.end),
      onDismiss = onHoverDismissed,
    )
  }
  if (signatureHelp != null && layout != null) {
    SignatureHelpPopup(
      cellHelp = signatureHelp,
      caret = caretRect(layout, signatureHelp.query.cursorOffset),
    )
  }
}

/**
 * Where the text cursor is within this field, in the text's own coordinates.
 *
 * The whole rect rather than just its bottom edge: the popup needs the *top* too, so it can sit
 * above the caret when there is no room below without covering the character being completed.
 *
 * No gutter or scroll term is added: the popup is emitted inside the field's `decorator`, whose
 * anchor's origin is the text layout's own - so [TextLayoutResult.getCursorRect]'s answer is
 * already in the space the `Popup` positions against.
 */
internal fun caretRect(layout: TextLayoutResult?, cursorOffset: Int): IntRect {
  val rect = layout?.getCursorRect(cursorOffset.coerceIn(0, layout.layoutInput.text.length))
    ?: return IntRect(0, 0, 0, 0)
  return IntRect(
    left = rect.left.toInt(),
    top = rect.top.toInt(),
    right = rect.right.toInt(),
    bottom = rect.bottom.toInt(),
  )
}
