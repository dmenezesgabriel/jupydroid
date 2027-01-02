package com.jupydroid.app.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What the bottom bar and its `⋮` ask of a kernel is one value when a caller asks the same thing
 * twice.
 *
 * The parameter rule ([CellHeaderState]'s doc, [NotebookKernelCommands]' own doc) puts the bar's
 * four acts in the type the menu already takes, and Compose decides whether to skip the bar by
 * comparing that value. [NotebookBar] only keeps skipping while its caller hands it acts it was
 * already given: a value built from those references compares equal at every recomposition, while
 * one built around a lambda the caller creates on the spot compares unequal and the bar is reached
 * whenever its parent is - the failure mode
 * [CellFieldAsksTest.anActBuiltAroundItsOwnCaptureIsNotTheSameValue] pins for the field family.
 *
 * ```
 * assertEquals(NotebookKernelCommands(onRunAll = runAll, onInterrupt = interrupt), …)
 * ```
 */
class NotebookKernelCommandsTest {
  @Test
  fun theSameBarActsTwiceAreOneValue() {
    val first = barCommands()
    val second = barCommands()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** A bar nobody wired - every row disabled, every act a no-op - is still one value. */
  @Test
  fun anUnwiredKernelIsOneValueEveryTime() {
    assertEquals(NotebookKernelCommands(), NotebookKernelCommands())
  }

  /** A kernel that started running is a different thing to draw, so the bar is drawn again. */
  @Test
  fun aKernelThatMovedIsAnotherValue() {
    assertNotEquals(
      NotebookKernelCommands(canRunAllAbove = true),
      NotebookKernelCommands(canRunAllAbove = false),
    )
  }

  /** The four acts the bar was told separately before they joined the menu's own value. */
  @Test
  fun theFourBarActsAreInTheOneValue() {
    val withoutRunAll = barCommands().copy(onRunAll = nothing)

    assertNotEquals(barCommands(), withoutRunAll)
  }

  /** The acts one caller holds, rebuilt from the same references at each call. */
  private fun barCommands() = NotebookKernelCommands(
    onRunAll = runAll,
    onInterrupt = interrupt,
    onRestart = restart,
    onRestartAndRunAll = restartAndRunAll,
  )

  private val runAll: () -> Unit = { }
  private val interrupt: () -> Unit = { }
  private val restart: () -> Unit = { }
  private val restartAndRunAll: () -> Unit = { }
  private val nothing: () -> Unit = { }
}
