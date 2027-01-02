package com.jupydroid.app.ui.terminal

import androidx.compose.runtime.Immutable

/**
 * What [TerminalCanvas] draws beside the emulator's own grid: the external row at its top edge and the
 * selection drawn reversed. A caller that passes neither gets the live screen with nothing selected.
 *
 * `topRow` is `0` for the live screen and negative once scrolled into scrollback. The block cursor is
 * drawn only at `topRow == 0`: the cursor's own row is always among the live screen's external rows,
 * so scrolling away from `0` moves it out of the window this draws (`TerminalCanvas`'s own rule).
 *
 * ```
 * TerminalCanvas(emulator, TerminalCanvasReading(topRow = -20))
 * ```
 */
@Immutable
data class TerminalCanvasReading(val topRow: Int = 0, val selection: TerminalTextSelection? = null)
