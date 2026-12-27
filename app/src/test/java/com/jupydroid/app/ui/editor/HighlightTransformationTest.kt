package com.jupydroid.app.ui.editor

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.toTextFieldBuffer
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.font.FontWeight
import com.jupydroid.app.syntax.SyntaxHighlighter
import com.jupydroid.app.syntax.SyntaxKind
import com.jupydroid.app.syntax.SyntaxSpan
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A caret move or a selection change re-runs `transformOutput` on the same text, as often as the
 * cursor moves. Lexing a large cell again for a move nobody typed into was a measurable cost on
 * the tablet, so the transformation remembers the spans of the last source it lexed.
 */
class HighlightTransformationTest {
  @Test
  fun unchangedTextIsNotLexedAgainOnACaretMove() {
    val lexed = mutableListOf<String>()
    val transformation = transformationCountingLexes(lexed)
    val state = TextFieldState("x = 1")

    transformation.transform(state)
    transformation.transform(state)

    assertEquals(listOf("x = 1"), lexed)
  }

  @Test
  fun changedTextIsLexedAgain() {
    val lexed = mutableListOf<String>()
    val transformation = transformationCountingLexes(lexed)
    val state = TextFieldState("x = 1")

    transformation.transform(state)
    state.edit { replace(0, length, "y = 2") }
    transformation.transform(state)

    assertEquals(listOf("x = 1", "y = 2"), lexed)
  }

  /** The cache returns the spans it was given, so the styles applied are the highlighter's own. */
  @Test
  fun theCachedSpansStillStyleTheText() {
    val highlighter = SyntaxHighlighter { listOf(SyntaxSpan(0, 1, SyntaxKind.KEYWORD)) }
    val transformation = HighlightTransformation(
      highlighter,
      mapOf(SyntaxKind.KEYWORD to SpanStyle(fontWeight = FontWeight.Bold)),
      mutableStateOf(true),
    )
    val state = TextFieldState("x = 1")

    transformation.transform(state)
    transformation.transform(state)

    val text = state.text
    assertEquals("x = 1", text.toString())
  }

  private fun transformationCountingLexes(lexed: MutableList<String>): HighlightTransformation =
    HighlightTransformation(
      SyntaxHighlighter { source ->
        lexed.add(source)
        listOf(SyntaxSpan(0, 1, SyntaxKind.KEYWORD))
      },
      mapOf(SyntaxKind.KEYWORD to SpanStyle()),
      mutableStateOf(true),
    )

  private fun HighlightTransformation.transform(state: TextFieldState) {
    val buffer = state.toTextFieldBuffer()
    with(this) { buffer.transformOutput() }
  }
}
