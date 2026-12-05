package com.jupydroid.app.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Test

/** The section's own count sentence, which the row and the clear log's confirmation both reuse. */
class DiagnosticsTextTest {
  @Test
  fun oneEntryIsSingular() {
    assertEquals("1 entry", entriesText(1))
  }

  @Test
  fun severalEntriesArePluralAndNoneIsToo() {
    assertEquals("2 entries", entriesText(2))
    assertEquals("0 entries", entriesText(0))
  }
}
