package com.jupydroid.app.terminal

/**
 * The byte after a bare `ESC`: either it opens a state of its own, or it is a whole command - and
 * what each of those commands does to the screen. **Every entry point returns where the sequence
 * goes next**, so [EscapeParser] routes and never decides.
 *
 * Transcribed from `TerminalEmulator.doEsc` and `doEscPound`, plus the two charset-designation arms
 * of its state dispatch (termux-app `3df69d1da197dd9bd71a3bafd902dffd720576b4`, Apache 2.0 - see
 * [TerminalGrid]).
 *
 * **The operations are here rather than on [TerminalScreen], which is where the reference puts
 * them too.** Each is reachable from an `ESC` sequence and from nowhere else, so `TerminalScreen`
 * would be carrying it for one caller apiece. Three go elsewhere for a reason of their own: DECSC
 * and DECRC stay on the screen because `CSI s` and `CSI u` reach them as well, and
 * lower-left is a cursor motion with no grid in it, so it is [TerminalCursor.moveToLowerLeft].
 * detekt's `TooManyFunctions` is what asked the question.
 *
 * **`_` (APC) is here too**, though it introduces no state of its own worth holding:
 * [EscapeState.ApplicationProgramCommand] discards everything until its terminator, so
 * `introduce` just names the state and [EscapeParser] does the rest.
 *
 * ```
 * val dispatch = EscapeDispatch(screen, strings, deviceControl)
 * dispatch.introduce('7'.code)   // DECSC: the cursor is put away
 * dispatch.introduce(']'.code)   // OSC: the string state, with an empty buffer
 * ```
 */
class EscapeDispatch(
  private val screen: TerminalScreen,
  private val strings: OperatingSystemCommand,
  private val deviceControl: DeviceControlString,
) {
  private val grid get() = screen.grid
  private val cursor get() = screen.cursor
  private val modes get() = screen.modes
  private val tabs get() = cursor.tabs

  /**
   * What DECBI and DECFI blank the column they open with: the current colours and **no effects**,
   * which is `TextStyle.encode(mForeColor, mBackColor, 0)` upstream rather than its `getStyle()`.
   */
  private val blankStyle: CellStyle
    get() = CellStyle.encode(screen.currentStyle.foreColor, screen.currentStyle.backColor, 0)

  /**
   * The bytes after `ESC` that open a state of their own, and where each goes. `]` and `P` empty
   * their string's buffer on the way in, which is why their rows are calls rather than states.
   */
  private val introducers: Map<Int, () -> EscapeState> = mapOf(
    POUND to { EscapeState.EscapePound },
    LEFT_PARENTHESIS to { EscapeState.DesignateG0 },
    RIGHT_PARENTHESIS to { EscapeState.DesignateG1 },
    CONTROL_SEQUENCE_INTRODUCER to { EscapeState.ControlSequence },
    OPERATING_SYSTEM_COMMAND to strings::startString,
    DEVICE_CONTROL_STRING to deviceControl::startString,
    APPLICATION_PROGRAM_COMMAND to { EscapeState.ApplicationProgramCommand },
  )

  /** Where the sequence goes next. Everything that is not an introducer is applied and ends here. */
  fun introduce(codePoint: Int): EscapeState {
    introducers[codePoint]?.let { return it() }
    applyCommand(codePoint)
    return EscapeState.Ground
  }

  /** `ESC ( C`: `0` designates the DEC Special Graphics set into G0, anything else ASCII. */
  fun designateG0(codePoint: Int): EscapeState {
    screen.charset.designateG0(codePoint == DEC_SPECIAL_GRAPHICS)
    return EscapeState.Ground
  }

  /** `ESC ) C`, the same for G1 - which SO invokes and SI puts away again. */
  fun designateG1(codePoint: Int): EscapeState {
    screen.charset.designateG1(codePoint == DEC_SPECIAL_GRAPHICS)
    return EscapeState.Ground
  }

  /**
   * `ESC # C`: DECALN, the screen alignment test, is the only one the reference implements. It
   * paints every cell an `E` and leaves the cursor where it stands.
   */
  fun applyPound(codePoint: Int): EscapeState {
    if (codePoint != ALIGNMENT_TEST) return EscapeState.Ground
    grid.blockSet(
      GridRectangle(left = 0, top = 0, width = screen.columns, height = screen.rows),
      ALIGNMENT_FILL,
      screen.currentStyle,
    )
    return EscapeState.Ground
  }

  /**
   * The `ESC` sequences that are one byte long. A byte no arm claims is **consumed and does
   * nothing**, which is the reference's `unknownSequence` arm: it logs, where there is nothing here
   * to log to, and then ends the sequence exactly as the ignored bytes do. SS2 and SS3 are among
   * those - the reference gives them arms of their own and both are empty, and it writes `'0'`
   * where SS3 is `'O'`, which no screen can tell apart from an unknown byte.
   */
  private val commands: Map<Int, () -> Unit> = mapOf(
    BACK_INDEX to ::backIndex,
    SAVE_CURSOR to screen::saveCursor,
    RESTORE_CURSOR to screen::restoreCursor,
    FORWARD_INDEX to ::forwardIndex,
    INDEX to screen::newLine,
    NEXT_LINE to ::nextLine,
    LOWER_LEFT to cursor::moveToLowerLeft,
    TAB_SET to tabs::setAtCursor,
    REVERSE_INDEX to ::reverseIndex,
    RESET_TO_INITIAL_STATE to ::resetToInitialState,
    APPLICATION_KEYPAD to { modes.set(DecMode.APPLICATION_KEYPAD, true) },
    NUMERIC_KEYPAD to { modes.set(DecMode.APPLICATION_KEYPAD, false) },
  )

  private fun applyCommand(codePoint: Int) {
    commands[codePoint]?.invoke()
  }

  /**
   * NEL. A linefeed that also returns to the first column - **which under origin mode is the left
   * margin**, not column 0. The off-case was written first, for want of any way to set a margin;
   * `ScrollRegionTest.nextLineRespectsTheLeftMargin` is what makes the two differ.
   */
  private fun nextLine() {
    val leftMargin = cursor.leftMargin
    cursor.moveToColumn(leftMargin.takeIf { modes.isSet(DecMode.ORIGIN) } ?: 0)
    screen.newLine()
  }

  /**
   * RI. Up one row, and at the top margin the screen moves *down* instead - there is no row above
   * to move onto. The row is decremented directly, as the reference does, so a pending wrap
   * survives the motion.
   */
  private fun reverseIndex() {
    if (cursor.row > cursor.topMargin) {
      cursor.row--
      return
    }
    val width = cursor.rightMargin - cursor.leftMargin
    val height = cursor.bottomMargin - (cursor.topMargin + 1)
    grid.blockCopy(
      GridRectangle(left = cursor.leftMargin, top = cursor.topMargin, width = width, height = height),
      GridCursor(row = cursor.topMargin + 1, column = cursor.leftMargin),
    )
    screen.blockClear(cursor.leftMargin, cursor.topMargin, width)
  }

  /** RIS. Everything [TerminalScreen.reset] does, and then the screen, the scrollback and home. */
  private fun resetToInitialState() {
    screen.reset()
    screen.buffers.clearTranscript()
    screen.blockClear(0, 0, screen.columns, screen.rows)
    cursor.moveWithinMargins(0, 0, screen.modes.isSet(DecMode.ORIGIN))
  }

  /**
   * DECBI. Left one column; at the left margin the region shifts right instead and a blank column
   * opens at the margin, with whatever passes the right margin lost.
   */
  private fun backIndex() {
    if (cursor.column > cursor.leftMargin) {
      cursor.column--
      return
    }
    val height = cursor.bottomMargin - cursor.topMargin
    val width = cursor.rightMargin - cursor.leftMargin - 1
    grid.blockCopy(
      GridRectangle(left = cursor.leftMargin, top = cursor.topMargin, width = width, height = height),
      GridCursor(row = cursor.topMargin, column = cursor.leftMargin + 1),
    )
    grid.blockSet(
      GridRectangle(left = cursor.leftMargin, top = cursor.topMargin, width = 1, height = height),
      ' '.code,
      blankStyle,
    )
  }

  /** DECFI. Right one column; at the right margin the region shifts left and the first is lost. */
  private fun forwardIndex() {
    if (cursor.column < cursor.rightMargin - 1) {
      cursor.column++
      return
    }
    val height = cursor.bottomMargin - cursor.topMargin
    val width = cursor.rightMargin - cursor.leftMargin - 1
    grid.blockCopy(
      GridRectangle(left = cursor.leftMargin + 1, top = cursor.topMargin, width = width, height = height),
      GridCursor(row = cursor.topMargin, column = cursor.leftMargin),
    )
    grid.blockSet(
      GridRectangle(left = cursor.rightMargin - 1, top = cursor.topMargin, width = 1, height = height),
      ' '.code,
      blankStyle,
    )
  }

  private companion object {
    /** DECKPAM and DECKPNM. The flag is all there is until something sends a key. */
    const val APPLICATION_KEYPAD = '='.code
    const val NUMERIC_KEYPAD = '>'.code

    const val POUND = '#'.code
    const val LEFT_PARENTHESIS = '('.code
    const val RIGHT_PARENTHESIS = ')'.code
    const val CONTROL_SEQUENCE_INTRODUCER = '['.code

    /** `]`. The buffer is emptied on the way in, which is why this arm is not just a state. */
    const val OPERATING_SYSTEM_COMMAND = ']'.code

    /** `P`. Emptied on the way in too, same as `]`. */
    const val DEVICE_CONTROL_STRING = 'P'.code

    /** `_`. No buffer to empty - every byte from here on is discarded rather than collected. */
    const val APPLICATION_PROGRAM_COMMAND = '_'.code

    /** The final byte of `ESC ( C` that means DEC Special Graphics rather than a Latin set. */
    const val DEC_SPECIAL_GRAPHICS = '0'.code

    /** `ESC # 8`, DECALN, and the letter it paints every cell with. */
    const val ALIGNMENT_TEST = '8'.code
    const val ALIGNMENT_FILL = 'E'.code

    const val BACK_INDEX = '6'.code
    const val SAVE_CURSOR = '7'.code
    const val RESTORE_CURSOR = '8'.code
    const val FORWARD_INDEX = '9'.code
    const val INDEX = 'D'.code
    const val NEXT_LINE = 'E'.code
    const val LOWER_LEFT = 'F'.code
    const val TAB_SET = 'H'.code
    const val REVERSE_INDEX = 'M'.code
    const val RESET_TO_INITIAL_STATE = 'c'.code
  }
}
