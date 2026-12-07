package com.jupydroid.app.ui.spaces

import com.jupydroid.app.domain.model.SpaceConfig
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant

/** What a Space's row says under its name: the id, the age, and the size once it is read. */
class SpaceMetaLineTest {
  private val created = Instant.parse("2026-12-01T00:00:00Z")
  private val now = created.plusSeconds(4 * 86_400L)
  private val space = SpaceConfig(id = "space-1", name = "Thesis", created = created)

  @Test
  fun aRowWhoseSizeIsNotReadYetIsItsIdAndAge() {
    assertEquals("space-1 · 4d ago", spaceMetaLine(space, now, sizeBytes = null))
  }

  @Test
  fun aReadRowAppendsItsSizeToTheSameLine() {
    assertEquals("space-1 · 4d ago · 1.0 GB", spaceMetaLine(space, now, sizeBytes = 1L shl 30))
  }
}
