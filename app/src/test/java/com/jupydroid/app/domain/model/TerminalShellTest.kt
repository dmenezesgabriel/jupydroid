package com.jupydroid.app.domain.model

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TerminalShellTest {
  private val sh = TERMINAL_SHELL_CATALOG.first { it.id == "sh" }
  private val zsh = TERMINAL_SHELL_CATALOG.first { it.id == "zsh" }

  /**
   * The catalog lists `sh` first - always present, the image's own busybox applet - then every
   * installable shell the section can offer; a shell joins only after it has run on the tablet.
   */
  @Test
  fun catalog_listsTheBundledShellFirstThenTheInstallableOnes() {
    assertEquals(listOf("sh", "zsh"), TERMINAL_SHELL_CATALOG.map { it.id })
    assertEquals("sh", sh.name)
    assertEquals("sh", sh.executable)
    assertEquals("zsh", zsh.name)
    assertEquals("zsh", zsh.executable)
  }

  /** Every entry names where its executable lands inside a Space's root, for `SHELL` and `shell_command`. */
  @Test
  fun catalog_namesEachShellsInRootPath() {
    TERMINAL_SHELL_CATALOG.forEach {
      assertTrue("${it.id}'s path '${it.path}' is not absolute", it.path.startsWith("/"))
    }
    assertEquals("/bin/sh", sh.path)
    assertEquals("/bin/zsh", zsh.path)
  }

  /** `sh` ships in the image so there is no script to run; `zsh` is the install the section offers. */
  @Test
  fun catalog_marksOnlyInstallableShellsInstallable() {
    assertFalse(sh.installable)
    assertTrue(zsh.installable)
    assertTrue(CHAT_HARNESS_CATALOG.all { it.installable })
  }

  /**
   * What a person reads before installing: the apk packages and the size the Alpine v3.23/aarch64
   * index measures for them - shipped as catalog data, like the harness entries'.
   */
  @Test
  fun catalog_statesWhatEachInstallAdds() {
    assertTrue(zsh.whatItAdds.contains("zsh"))
    assertTrue(zsh.whatItAdds.contains("oh-my-zsh"))
    assertTrue(zsh.whatItAdds.contains("zsh-autosuggestions"))
    assertTrue(zsh.whatItAdds.contains("MiB"))
  }

  /** No shell is a persona: no version range is ever required of one. */
  @Test
  fun catalog_requiresNoVersionOfAShell() {
    TERMINAL_SHELL_CATALOG.forEach { entry ->
      assertEquals("${entry.id} requires a version", null, entry.requiredVersion)
    }
  }

  /** Both kinds fill the one contract a section draws - the greppable test the extract exists for. */
  @Test
  fun catalogsFillTheOneContract() {
    val entries: List<CatalogEntry> = CHAT_HARNESS_CATALOG + TERMINAL_SHELL_CATALOG
    assertEquals(4, entries.size)
    entries.forEach { entry ->
      assertTrue("${entry.id} has no executable", entry.executable.isNotBlank())
      assertTrue("${entry.id} has nothing to show", entry.name.isNotBlank() && entry.whatItAdds.isNotBlank())
    }
  }
}
