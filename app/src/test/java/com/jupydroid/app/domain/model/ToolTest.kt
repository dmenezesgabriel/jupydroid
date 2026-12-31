package com.jupydroid.app.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Tools catalog: the official Google Colab CLI, and the one contract every catalog fills. */
class ToolTest {
  private val colab = TERMINAL_TOOL_CATALOG.first { it.id == "google-colab-cli" }

  @Test
  fun catalog_holdsTheOfficialColabCli() {
    val ids = TERMINAL_TOOL_CATALOG.map { it.id }
    assertEquals(listOf("google-colab-cli"), ids)
    assertEquals("Colab CLI", colab.name)
    assertEquals("colab", colab.executable)
    assertTrue(colab.installable)
    assertNull(colab.requiredVersion)
  }

  @Test
  fun catalog_statesThePinnedReleaseAndMeasuredSize() {
    val whatItAdds = colab.whatItAdds
    assertTrue(whatItAdds.contains("0.8.1"))
    assertTrue(whatItAdds.contains("MiB"))
  }

  @Test
  fun catalogsFillTheOneContract() {
    val entries: List<CatalogEntry> = CHAT_HARNESS_CATALOG + TERMINAL_SHELL_CATALOG + TERMINAL_TOOL_CATALOG
    assertEquals(5, entries.size)
    entries.forEach { entry ->
      val executable = entry.executable
      val name = entry.name
      val whatItAdds = entry.whatItAdds
      assertTrue("${entry.id} has no executable", executable.isNotBlank())
      assertTrue("${entry.id} has nothing to show", name.isNotBlank() && whatItAdds.isNotBlank())
    }
  }
}
