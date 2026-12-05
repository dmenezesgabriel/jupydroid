package com.jupydroid.app.terminal

/**
 * The control sequences that address the cursor: the motions, the tab stops, and the ANSI.SYS
 * save and restore.
 *
 * Transcribed from the cursor arms of `TerminalEmulator.doCsi` (termux-app
 * `3df69d1da197dd9bd71a3bafd902dffd720576b4`, Apache 2.0 - see [TerminalGrid]). A class of its own
 * because `doCsi` is 327 lines and detekt's `LongMethod` is 20: the final bytes arrive in groups,
 * and each group gets the applier that owns it - this one, and [ScreenEditing] for the erases.
 *
 * **Six of these respect origin mode** - CUP, HVP, CNL, CPL, HPA and VPR all go through
 * [TerminalCursor.moveWithinMargins], whose effective margins are the scrolling region when DECOM
 * is on and the whole screen when it is off. They were first written as the origin-mode-off case,
 * for want of any way to set a margin, and re-pointed at the real clamp once [ScrollMargins]
 * existed.
 *
 * **CUU and CUD do not** - they clamp to the screen, which is the reference's behaviour and
 * termux-app#1340's fix: a scrolling region bounds what scrolls, not where the cursor may go.
 *
 * ```
 * CursorAddressing(screen).apply('H'.code, parameters)   // CUP: row and column, one-based
 * ```
 */
class CursorAddressing(private val screen: TerminalScreen) {
  private val cursor get() = screen.cursor

  /** Act on [finalByte] if it is one of these sequences, and say whether it was. */
  fun apply(finalByte: Int, parameters: EscapeParameters): Boolean =
    moveCursor(finalByte, parameters) || storeCursorOrClearTabs(finalByte, parameters)

  /**
   * The motions. Every one reads its count with a zero meaning "unstated", so `CSI 0 A` moves one
   * row exactly as a bare `CSI A` does. A final byte with no row is not a motion.
   */
  private fun moveCursor(finalByte: Int, parameters: EscapeParameters): Boolean {
    val motion = motions[finalByte] ?: return false
    motion(
      parameters.at(0, default = 1, treatZeroAsDefault = true),
      parameters.at(1, default = 1, treatZeroAsDefault = true),
    )
    return true
  }

  /**
   * What each motion does with the sequence's first parameter, and - for CUP and HVP alone - the
   * second. The two that share a meaning upstream (CUF and HPR) and the two that share a final byte
   * (CUP and HVP) get a row apiece.
   */
  private val motions: Map<Int, (Int, Int) -> Unit> = mapOf(
    CURSOR_UP to { count, _ -> cursor.moveToRow(maxOf(0, cursor.row - count)) },
    CURSOR_DOWN to { count, _ -> cursor.moveToRow(minOf(screen.rows - 1, cursor.row + count)) },
    CURSOR_FORWARD to { count, _ -> cursor.moveToColumn(minOf(cursor.rightMargin - 1, cursor.column + count)) },
    COLUMN_RELATIVE to { count, _ -> cursor.moveToColumn(minOf(cursor.rightMargin - 1, cursor.column + count)) },
    CURSOR_BACK to { count, _ -> cursor.moveToColumn(maxOf(cursor.leftMargin, cursor.column - count)) },
    NEXT_LINE to { count, _ -> moveWithinMargins(cursor.row + count, 0) },
    PREVIOUS_LINE to { count, _ -> moveWithinMargins(cursor.row - count, 0) },
    COLUMN_ABSOLUTE to { count, _ -> cursor.moveToColumn(minOf(maxOf(1, count), screen.columns) - 1) },
    POSITION to { row, column -> moveWithinMargins(row - 1, column - 1) },
    POSITION_ALIAS to { row, column -> moveWithinMargins(row - 1, column - 1) },
    COLUMN_ABSOLUTE_RELATIVE_TO_ORIGIN to { count, _ -> moveWithinMargins(cursor.row, count - 1) },
    ROW_ABSOLUTE to { count, _ -> cursor.moveToRow(minOf(maxOf(1, count), screen.rows) - 1) },
    ROW_RELATIVE to { count, _ -> moveWithinMargins(cursor.row + count, cursor.column) },
    FORWARD_TABULATION to { count, _ -> cursor.moveToColumn(cursor.tabs.next(count)) },
    BACKWARD_TABULATION to { count, _ -> cursor.column = cursor.tabs.previous(count) },
  )

  /** [TerminalCursor.moveWithinMargins] with the mode this screen is in, which is all five want. */
  private fun moveWithinMargins(row: Int, column: Int) =
    cursor.moveWithinMargins(row, column, screen.modes.isSet(DecMode.ORIGIN))

  /**
   * The cursor store and the tab clears. **`CSI s` only reaches here when DECLRMM is off**, which
   * is the reference's own guard: with the mode on it is DECSLRM, and [ScrollMargins] claims the
   * byte before this applier is offered it.
   */
  private fun storeCursorOrClearTabs(finalByte: Int, parameters: EscapeParameters): Boolean {
    val storeOrClear = cursorStores[finalByte] ?: return false
    storeOrClear(parameters.at(0, default = 0, treatZeroAsDefault = true))
    return true
  }

  /** What each of the three does with TBC's parameter, which only the clear reads. */
  private val cursorStores: Map<Int, (Int) -> Unit> = mapOf(
    SAVE_CURSOR to { _ -> screen.saveCursor() },
    RESTORE_CURSOR to { _ -> screen.restoreCursor() },
    CLEAR_TAB_STOP to { mode -> clearTabStop(mode) },
  )

  /** Every other parameter of TBC is specified to have no effect, and the reference obeys that. */
  private fun clearTabStop(mode: Int) {
    if (mode == CLEAR_STOP_AT_CURSOR) cursor.tabs.clearAtCursor()
    if (mode == CLEAR_EVERY_STOP) cursor.tabs.clearAll()
  }

  private companion object {
    const val CURSOR_UP = 'A'.code
    const val CURSOR_DOWN = 'B'.code
    const val CURSOR_FORWARD = 'C'.code
    const val CURSOR_BACK = 'D'.code
    const val NEXT_LINE = 'E'.code
    const val PREVIOUS_LINE = 'F'.code

    /** CHA. */
    const val COLUMN_ABSOLUTE = 'G'.code

    /** CUP, and HVP under a second final byte that means the same thing. */
    const val POSITION = 'H'.code
    const val POSITION_ALIAS = 'f'.code

    /** CHT and CBT. */
    const val FORWARD_TABULATION = 'I'.code
    const val BACKWARD_TABULATION = 'Z'.code

    /** HPA, which is CHA through `setCursorPosition` and so respects origin mode where CHA does not. */
    const val COLUMN_ABSOLUTE_RELATIVE_TO_ORIGIN = '`'.code

    /** HPR, which ISO 6429 defines and xterm answers exactly as it answers CUF. */
    const val COLUMN_RELATIVE = 'a'.code

    /** VPA and VPR. */
    const val ROW_ABSOLUTE = 'd'.code
    const val ROW_RELATIVE = 'e'.code

    /** TBC, and the two of its parameters that do anything. */
    const val CLEAR_TAB_STOP = 'g'.code
    const val CLEAR_STOP_AT_CURSOR = 0
    const val CLEAR_EVERY_STOP = 3

    /** ANSI.SYS's cursor store, which DECSC and DECRC share the saved state with. */
    const val SAVE_CURSOR = 's'.code
    const val RESTORE_CURSOR = 'u'.code
  }
}
