package com.jupydroid.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * `pluralOf` - the one place the app spells English's one-versus-many rule.
 *
 * The sentences that use it are pinned whole elsewhere (`ReplaceAllMessagesTest`'s sixteen,
 * `SearchSidePanelTest`'s four counts), so what this holds is the rule they agree on: one is the
 * singular, and zero is the plural.
 */
class PluralTextTest {
  @Test
  fun oneTakesTheSingular() {
    assertEquals("file", pluralOf(1, "file"))
  }

  @Test
  fun zeroAndManyTakeThePlural() {
    assertEquals("file", pluralOf(1, "file"))
    assertEquals("files", pluralOf(0, "file"))
    assertEquals("files", pluralOf(2, "file"))
  }

  /** Appending an `s` is not the rule, so the shape both forms when they differ. */
  @Test
  fun anIrregularPluralIsNamedAtTheCallSite() {
    assertEquals("match", pluralOf(1, "match", "matches"))
    assertEquals("matches", pluralOf(2, "match", "matches"))
  }
}
