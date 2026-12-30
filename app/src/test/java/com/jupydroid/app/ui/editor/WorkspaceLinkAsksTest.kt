package com.jupydroid.app.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What a document's workspace links ask their caller is one value, and the heading act a Console
 * does not wire is one value too.
 *
 * [WorkspaceLinksFollowed] took three acts beside its snackbar and its content. They travel as
 * [WorkspaceLinkAsks], because the caller already holds the lambdas they act with (ADR-0240).
 *
 * ```
 * WorkspaceLinkAsks(openDocument = { … }, onGoToFolder = { … })
 * ```
 */
class WorkspaceLinkAsksTest {
  private val openDocument: (String) -> Unit = {}
  private val goToFolder: (String) -> Unit = {}
  private val jumpToHeadingAnchor: (String) -> Boolean = { true }

  @Test
  fun theSameActsTwiceAreOneValue() {
    val first = WorkspaceLinkAsks(openDocument, goToFolder, jumpToHeadingAnchor)
    val second = WorkspaceLinkAsks(openDocument, goToFolder, jumpToHeadingAnchor)

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** A Console has no headings: the heading act it does not wire misses every fragment, as one value. */
  @Test
  fun theUnwiredHeadingActMissesEveryFragmentAsOneValue() {
    val first = WorkspaceLinkAsks(openDocument, goToFolder)
    val second = WorkspaceLinkAsks(openDocument, goToFolder)

    assertFalse(first.jumpToHeadingAnchor("Results"))
    assertFalse(first.jumpToHeadingAnchor(""))
    assertEquals(first, second)
  }

  /** Every act a caller wires is a fact of its own, not something the holder averages away. */
  @Test
  fun everyActIsInTheOneValue() {
    val base = WorkspaceLinkAsks(openDocument, goToFolder, jumpToHeadingAnchor)

    assertNotEquals(base, WorkspaceLinkAsks({ _: String -> }, goToFolder, jumpToHeadingAnchor))
    assertNotEquals(base, WorkspaceLinkAsks(openDocument, { _: String -> }, jumpToHeadingAnchor))
    assertNotEquals(base, WorkspaceLinkAsks(openDocument, goToFolder, { false }))
  }

  /**
   * The failure mode ADR-0239 predicted, pinned: an act built on the spot is a fresh instance at
   * every call, so a holder around one never compares equal.
   */
  @Test
  fun anActBuiltOnTheSpotIsNotTheSameValue() {
    assertNotEquals(
      WorkspaceLinkAsks(openDocument, goToFolder, { true }),
      WorkspaceLinkAsks(openDocument, goToFolder, { true }),
    )
  }
}
