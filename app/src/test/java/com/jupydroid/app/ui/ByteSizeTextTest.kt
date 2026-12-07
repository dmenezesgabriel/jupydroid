package com.jupydroid.app.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ByteSizeTextTest {
  @Test
  fun underAKilobyteIsWholeBytes() {
    assertEquals("0 B", byteSizeText(0))
    assertEquals("1023 B", byteSizeText(1023))
  }

  @Test
  fun aKilobyteIsFromTwoToThe10thWithOneDecimal() {
    assertEquals("1.0 KB", byteSizeText(1024))
    assertEquals("2.9 KB", byteSizeText(2_970))
  }

  @Test
  fun aMegabyteIsFromTwoToThe20th() {
    assertEquals("1.0 MB", byteSizeText(1_048_576))
  }

  /** A Space's tree is measured in GB, where the settings' log never went. */
  @Test
  fun aGigabyteIsFromTwoToThe30th() {
    assertEquals("1.0 GB", byteSizeText(1L shl 30))
    assertEquals("1.5 GB", byteSizeText(1_610_612_736))
  }

  @Test
  fun aTerabyteIsFromTwoToThe40th() {
    assertEquals("1.0 TB", byteSizeText(1L shl 40))
  }

  /** One byte under the next unit keeps the larger number rather than rounding up a unit. */
  @Test
  fun aByteUnderAGigabyteIsStillInMegabytes() {
    assertEquals("1024.0 MB", byteSizeText((1L shl 30) - 1))
  }
}
