package com.jupydroid.app.ui.terminal

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import com.jupydroid.app.terminal.CellStyle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What one [CellStyle] becomes for Compose to draw: weight, slant and decoration off the effect bits,
 * and a colour resolved only when it is a palette index rather than an opaque ARGB value -
 * `TerminalRenderer.drawTextRun`'s own mapping (termux-app `3df69d1d`).
 */
class GlyphStyleTest {
  private val ink = 0xFF112233.toInt()

  @Test
  fun weightAndSlantComeFromTheEffectBits() {
    val plain = styleFor(TextStyle.Default, CellStyle.NORMAL, foreColor = ink)
    assertNull(plain.fontWeight)
    assertNull(plain.fontStyle)
    assertNull(plain.textDecoration)
    assertEquals(Color(ink), plain.color)

    val bold = styleFor(TextStyle.Default, styled(CellStyle.BOLD), foreColor = ink)
    assertEquals(FontWeight.Bold, bold.fontWeight)
    assertNull(bold.fontStyle)

    val italic = styleFor(TextStyle.Default, styled(CellStyle.ITALIC), foreColor = ink)
    assertEquals(FontStyle.Italic, italic.fontStyle)
    assertNull(italic.fontWeight)
  }

  /** Blink brightens a run the way bold does, so both draw bold - the reference's own rule. */
  @Test
  fun blinkDrawsBoldToo() {
    assertEquals(FontWeight.Bold, styleFor(TextStyle.Default, styled(CellStyle.BLINK), foreColor = ink).fontWeight)
  }

  @Test
  fun theDecorationCombinesWhicheverEffectsTheRunSets() {
    assertNull(textDecorationFor(effect = 0))
    assertEquals(TextDecoration.Underline, textDecorationFor(CellStyle.UNDERLINE))
    assertEquals(TextDecoration.LineThrough, textDecorationFor(CellStyle.STRIKETHROUGH))
    assertEquals(
      TextDecoration.combine(listOf(TextDecoration.Underline, TextDecoration.LineThrough)),
      textDecorationFor(CellStyle.UNDERLINE or CellStyle.STRIKETHROUGH),
    )
  }

  @Test
  fun anOpaqueColourIsTakenAsItselfAndAnIndexIsLookedUp() {
    val looked = mutableListOf<Int>()
    val lookup: (Int) -> Int = { index ->
      looked += index
      0xFF00FF00.toInt()
    }

    assertEquals(ink, resolvedColor(ink, lookup))
    assertTrue("a truecolor value is drawn as it is, never looked up", looked.isEmpty())

    assertEquals(0xFF00FF00.toInt(), resolvedColor(7, lookup))
    assertEquals(listOf(7), looked)
  }

  private fun styled(effect: Int): CellStyle =
    CellStyle.encode(CellStyle.COLOR_INDEX_FOREGROUND, CellStyle.COLOR_INDEX_BACKGROUND, effect)
}
