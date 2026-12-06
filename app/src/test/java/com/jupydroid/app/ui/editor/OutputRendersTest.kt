package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.model.CellOutput
import com.jupydroid.app.domain.model.StreamName
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

/**
 * The one render per output content, which four drawing paths share - see [OutputRenders]'s
 * docstring for why the memo is beside [render] rather than in a composable.
 */
class OutputRendersTest {
  private val rendered = mutableListOf<CellOutput>()
  private val renders = OutputRenders { output ->
    rendered += output
    RenderedOutput.Text((output as CellOutput.Stream).text, isError = false)
  }

  /** The same output object is one render: the second drawing path reads the first answer. */
  @Test
  fun theSameOutputIsRenderedOnce() {
    val output = stream("one\n")

    val first = renders.of(output)
    val second = renders.of(output)

    assertEquals(1, rendered.size)
    assertSame(first, second)
  }

  /** Two instances holding the same content are one render, which is what the state hands over. */
  @Test
  fun equalOutputsShareTheRender() {
    renders.of(stream("one\n"))
    renders.of(stream("one\n"))

    assertEquals(1, rendered.size)
  }

  /** A stream's next chunk is a different output, and renders on its own. */
  @Test
  fun aDifferentOutputRendersAgain() {
    renders.of(stream("one\n"))
    renders.of(stream("one\ntwo\n"))

    assertEquals(2, rendered.size)
  }

  /**
   * A drawable-nothing output is remembered as one: `getOrPut` would recompute a null answer on
   * every frame, which is one `when` arm per output per keystroke.
   */
  @Test
  fun aRenderOfNothingIsRememberedAsOne() {
    val calls = mutableListOf<CellOutput>()
    val empty = OutputRenders { output ->
      calls += output
      null
    }
    val clear = CellOutput.ClearOutput()

    assertNull(empty.of(clear))
    assertNull(empty.of(clear))
    assertEquals(1, calls.size)
  }

  private fun stream(text: String) = CellOutput.Stream(StreamName.STDOUT, text)
}
