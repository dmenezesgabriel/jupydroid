package com.jupydroid.app.ui.editor

import androidx.compose.runtime.mutableStateOf
import com.jupydroid.app.domain.port.LanguageSignature
import com.jupydroid.app.domain.port.LanguageSignatureHelp
import com.jupydroid.app.syntax.SyntaxHighlighter
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The ask a cell's typing sends the language server - VS Code's `parameterHintsModel`: a typed
 * `(` (or `,`, `=`) asks while the caret is inside a call, every change inside the call re-asks,
 * and leaving the field is the one event that forgets the text.
 *
 * The ask is the observable half - `signatureHelpAt` is the port, so the server sees these
 * (code, caret) pairs - and `SignatureHelpPopupTest` reads the other, what the card draws.
 *
 * ```
 * answering.handle("os.path.join" to 12)   // nothing: no trigger char, not armed
 * answering.handle("os.path.join(" to 13)  // asked at 13: the typed `(`
 * ```
 */
class SignatureHelpAnsweringTest {
  private val asked = mutableListOf<SignatureHelpQuery>()
  private val card = mutableStateOf<CellSignatureHelp?>(null)
  private val answering = SignatureHelpAnswering(
    highlighter = SyntaxHighlighter { emptyList() },
    askServer = { code, cursorOffset ->
      asked += SignatureHelpQuery(code, cursorOffset)
      HELP
    },
    signatureHelp = card,
  )

  /**
   * The frame before a keystroke asks nothing, and it is still the text that keystroke is diffed
   * against. Forgetting it makes every typed trigger invisible - the regression this test pins.
   */
  @Test
  fun aTypedOpener_afterAFrameThatAskedNothing_asksAtTheCaret() = runBlocking {
    answering.handle("os.path.join" to 12)
    answering.handle("os.path.join(" to 13)

    assertEquals(listOf(SignatureHelpQuery("os.path.join(", 13)), asked)
    assertNotNull(card.value)
  }

  /** Once armed, an ordinary char inside the call re-asks - `onModelContentChange`. */
  @Test
  fun aChangeInsideTheCallOnceArmed_reasks() = runBlocking {
    answering.handle("os.path.join" to 12)
    answering.handle("os.path.join(" to 13)
    answering.handle("os.path.join(a" to 14)

    assertEquals(listOf(13, 14), asked.map { it.cursorOffset })
  }

  /**
   * Focus leaving the field is the one event that forgets the text: the frame after a refocus is
   * not a keystroke, so a `,` that is merely *in* the text must not re-arm the hints.
   */
  @Test
  fun aFocusLoss_forgetsTheTextARefocusIsNotAKeystroke() = runBlocking {
    answering.handle("os.path.join" to 12)
    answering.handle("os.path.join(" to 13)
    answering.handle(null)
    answering.handle("os.path.join(," to 14)

    assertEquals(listOf(13), asked.map { it.cursorOffset })
    assertNull(card.value)
  }

  private companion object {
    val HELP = LanguageSignatureHelp(signatures = listOf(LanguageSignature(label = "join(path)")))
  }
}
