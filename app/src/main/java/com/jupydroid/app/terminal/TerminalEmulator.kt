package com.jupydroid.app.terminal

/**
 * The screen's geometry: its columns and rows, and the pixel size `CSI 14 t` and `CSI 16 t` report
 * a cell as. The cell pixels default to the reference's 13 by 15 until `ui/terminal/` measures a
 * real cell.
 *
 * ```
 * TerminalDimensions(columns = 80, rows = 24)
 * ```
 */
data class TerminalDimensions(
  val columns: Int,
  val rows: Int,
  val cellWidthPixels: Int = TerminalEmulator.DEFAULT_CELL_WIDTH_PIXELS,
  val cellHeightPixels: Int = TerminalEmulator.DEFAULT_CELL_HEIGHT_PIXELS,
)

/**
 * A shell's bytes become a screen: UTF-8 decoding, the C0 control characters, and the printable
 * code points in between.
 *
 * Transcribed from `TerminalEmulator.append` / `processByte` / `processCodePoint`
 * (`terminal-emulator/src/main/java/com/termux/terminal/TerminalEmulator.java`, termux-app
 * `3df69d1da197dd9bd71a3bafd902dffd720576b4`, Apache 2.0 under that repository's `LICENSE.md`
 * exception). **What is here is the reference's ground state** - which is why a control character
 * it does not name is dropped rather than drawn; everything after an `ESC` belongs to
 * [EscapeParser].
 *
 * ```
 * val emulator = TerminalEmulator(
 *   TerminalDimensions(columns = 80, rows = 24),
 *   notices = Silent,
 *   replies = Ignored,
 * )
 * "ls\r\n".toByteArray().let { emulator.append(it, it.size) }
 * ```
 */
class TerminalEmulator(
  dimensions: TerminalDimensions,
  private val notices: TerminalNotices,
  private val replies: TerminalReplies,
  palette: TerminalPalette = TerminalPalette.REFERENCE,
  transcriptRows: Int = DEFAULT_TRANSCRIPT_ROWS,
) {
  val screen = TerminalScreen(
    dimensions.columns,
    dimensions.rows,
    totalRowsFor(transcriptRows),
    TerminalColors(palette, notices),
  )

  /** What the shell has called this terminal, which `ui/terminal/` draws and `CSI 22/23 t` stacks. */
  val title = WindowTitle(notices)
  private val decoder = Utf8Decoder()
  private val reporting = TerminalReporting(
    screen,
    replies,
    title,
    dimensions.cellWidthPixels,
    dimensions.cellHeightPixels,
  )
  private val parser = EscapeParser(
    screen,
    reporting,
    title,
    ColorCommands(screen.colors, replies),
    ClipboardCommand(notices),
    DeviceControlString(replies),
  )

  /** DECSET 25 (DECTCEM): whether the cursor should be drawn. `ui/terminal/` reads it to decide. */
  val isCursorEnabled: Boolean get() = screen.modes.isSet(DecMode.CURSOR_ENABLED)

  /** DECSET 1 (DECCKM): whether an arrow key is sent as SS3 rather than CSI, read by the keyboard. */
  val isApplicationCursorKeys: Boolean get() = screen.modes.isSet(DecMode.APPLICATION_CURSOR_KEYS)

  /** Feed the first [length] bytes of [buffer], typically one read from the pseudoterminal. */
  fun append(buffer: ByteArray, length: Int) {
    for (index in 0 until length) processByte(buffer[index])
  }

  /**
   * Text pasted into the terminal as though typed. Transcribed from `TerminalEmulator.paste`
   * (termux-app `3df69d1da197dd9bd71a3bafd902dffd720576b4`, Apache 2.0 - see [TerminalGrid]):
   * `ESC` and the C1 control range are stripped outright - a pasted escape sequence is not
   * something a shell should see reinterpreted - and CRLF/LF become CR, matching a key press;
   * bracketed paste wraps the sanitized text under DECSET 2004.
   */
  fun paste(text: String) {
    val withoutEscapes = text.replace(STRIP_PATTERN, "")
    val sanitized = withoutEscapes.replace(NEWLINE_PATTERN, "\r")
    val modes = screen.modes
    val bracketed = modes.isSet(DecMode.BRACKETED_PASTE)
    if (bracketed) replies.reply(START_PASTE)
    replies.reply(sanitized)
    if (bracketed) replies.reply(END_PASTE)
  }

  /**
   * The public entry point. [cellWidthPixels]/[cellHeightPixels] default to "unchanged" - a plain
   * columns/rows resize must not reset what a caller already reported, so
   * both are read together or not at all, mirroring the reference's own
   * `resize(columns, rows, cellWidthPixels, cellHeightPixels)` - it never means "reset one and
   * leave the other," since a caller that has measured a cell always has both.
   */
  fun resize(columns: Int, rows: Int, cellWidthPixels: Int? = null, cellHeightPixels: Int? = null) {
    screen.resize(columns, rows)
    if (cellWidthPixels != null && cellHeightPixels != null) {
      reporting.updateCellPixels(cellWidthPixels, cellHeightPixels)
    }
  }

  /** Back to a freshly opened terminal, keeping what is on screen. */
  fun reset() {
    decoder.reset()
    parser.finishSequence()
    screen.reset()
  }

  /**
   * An abandoned sequence writes its replacement character **straight to the screen** rather than
   * going back through [processCodePoint]: the reference bypasses its own state machine here, and
   * it has to, since a replacement character is not something the shell sent.
   */
  private fun processByte(byte: Byte) {
    when (val result = decoder.decode(byte)) {
      is Utf8Result.Consumed -> Unit
      is Utf8Result.Decoded -> processCodePoint(result.codePoint)
      is Utf8Result.Abandoned -> {
        screen.writeCodePoint(UNICODE_REPLACEMENT_CHAR)
        processByte(result.byte)
      }
    }
  }

  /**
   * The C0 controls are dispatched **before** the escape state is looked at, as the reference
   * dispatches them: a carriage return inside a half-read sequence moves the cursor and the
   * sequence goes on.
   *
   * **Two of them ask the state first, and only two.** A `BEL` ends an `OSC` string where it would
   * otherwise ring, and an `ESC` opens that string's terminator where it would otherwise start a
   * new sequence - which is the reference's `case 7` and `case 27`. **`ESC` also asks a second
   * state**, still at the same `case 27`: inside a `DCS` string it is dropped outright rather than
   * looked ahead, since that reference guard is `mEscapeState == ESC_P` - a state of its own, not a
   * widening of the `OSC` one. Every other control keeps acting on the
   * screen while a string collects, measured rather than assumed: a carriage return inside an `OSC`
   * returns the carriage and is not collected into the title.
   *
   * **One state asks first and takes everything, not just two controls.** Inside
   * [EscapeParser.isApplicationProgramCommand] the reference's own early return runs *before* this
   * method's switch at all - "the APC string might be arbitrary non-printable characters, so
   * handle that early" - so not even `CR` or `CAN` act while an APC string is open; every byte is
   * discarded into it.
   */
  private fun processCodePoint(codePoint: Int) {
    if (parser.isApplicationProgramCommand) {
      parser.accept(codePoint)
      return
    }
    if (handleControlCharacter(codePoint) || parser.accept(codePoint)) return
    // A control character nothing above claimed is dropped, never drawn.
    if (codePoint >= FIRST_PRINTABLE) screen.writeCodePoint(codePoint)
  }

  /**
   * The C0 controls this state acts on, and what each does to the screen. **[NUL] is here to be
   * swallowed**, and a byte with no row is not a control character of ours - the caller draws what
   * it is.
   */
  private val controlCharacters: Map<Int, () -> Unit> = mapOf(
    NUL to {},
    CAN to ::abandonSequence,
    SUB to ::abandonSequence,
    BEL to ::bell,
    BS to screen::backspace,
    HT to screen::horizontalTab,
    LF to screen::newLine,
    VT to screen::newLine,
    FF to screen::newLine,
    CR to screen::carriageReturn,
    SO to { screen.charset.mapToGL(1) },
    SI to { screen.charset.mapToGL(0) },
    ESC to ::onEscape,
  )

  /** The C0 controls this state acts on; false means "not a control character of ours". */
  private fun handleControlCharacter(codePoint: Int): Boolean {
    val control = controlCharacters[codePoint] ?: return false
    control()
    return true
  }

  /** `BEL`: it ends a string being collected, and rings anywhere else. */
  private fun bell() {
    when (parser.isCollectingString) {
      true -> parser.accept(BEL)
      false -> notices.onBell()
    }
  }

  /**
   * `case 27`. Inside an `OSC` string this is the first half of its terminator; inside a `DCS`
   * string it is dropped outright, per [EscapeParser.isDeviceControlString]'s own KDoc; otherwise
   * it starts a new sequence. Split out of [handleControlCharacter] to keep that `when` under
   * detekt's cyclomatic-complexity cap - the branch count did not change, only where it is counted.
   */
  private fun onEscape() {
    if (parser.isCollectingString) {
      parser.accept(ESC)
      return
    }
    if (!parser.isDeviceControlString) parser.start()
  }

  /**
   * CAN and SUB abandon a sequence where it stands and leave a `DEL` on the screen - which the
   * reference writes straight through, bypassing its own state machine, since a `DEL` nobody sent
   * is not something to re-parse. Outside a sequence both do nothing at all.
   */
  private fun abandonSequence() {
    if (!parser.isParsing) return
    parser.finishSequence()
    screen.writeCodePoint(DELETE)
  }

  companion object {
    /**
     * Rows of screen plus scrollback, when the caller names none. JupyterLab's own default -
     * `packages/terminal/src/tokens.ts:107,160`, `scrollback: 1000` - taken over the reference's
     * 2000, and the choice between them is deliberate: JupyterLab is authoritative for
     * *behaviour*, and scrollback depth is behaviour, not presentation.
     */
    const val DEFAULT_TRANSCRIPT_ROWS = 1000

    /**
     * What `CSI 14 t` and `CSI 16 t` report a cell as when nobody has measured one. The
     * reference takes these as constructor arguments too, and its own tests pass 13 by 15;
     * **`ui/terminal/` measures a real cell** and passes it here.
     */
    const val DEFAULT_CELL_WIDTH_PIXELS = 13
    const val DEFAULT_CELL_HEIGHT_PIXELS = 15

    const val MIN_TRANSCRIPT_ROWS = 100
    const val MAX_TRANSCRIPT_ROWS = 50_000

    private const val NUL = 0
    private const val BEL = 7
    private const val BS = 8
    private const val HT = 9
    private const val LF = 10
    private const val VT = 11
    private const val FF = 12
    private const val CR = 13
    private const val SO = 14
    private const val SI = 15
    private const val CAN = 24
    private const val ESC = 27
    private const val SUB = 26

    /** What CAN and SUB leave behind when they abandon a sequence. */
    private const val DELETE = 127

    /** `ESC` and the C1 control range `0x80..0x9F`, removed outright before anything else. */
    private val STRIP_PATTERN = Regex("[\u001B\u0080-\u009F]")
    private val NEWLINE_PATTERN = Regex("\r?\n")
    private const val START_PASTE = "\u001B[200~"
    private const val END_PASTE = "\u001B[201~"

    /** Space. Everything below it is a control character. */
    private const val FIRST_PRINTABLE = 32

    private fun totalRowsFor(transcriptRows: Int): Int =
      transcriptRows.takeIf { it in MIN_TRANSCRIPT_ROWS..MAX_TRANSCRIPT_ROWS } ?: DEFAULT_TRANSCRIPT_ROWS
  }
}
