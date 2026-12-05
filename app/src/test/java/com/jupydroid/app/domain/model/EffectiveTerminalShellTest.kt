package com.jupydroid.app.domain.model

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * [effectiveTerminalShell] keeps [effectiveDefaultKernel]'s contract: a stored pick the disk still
 * has is honoured, anything else falls back to `sh` - never a start that fails over an `apk del`.
 */
class EffectiveTerminalShellTest {
  private val sh = TERMINAL_SHELL_CATALOG.first { it.id == "sh" }
  private val zsh = TERMINAL_SHELL_CATALOG.first { it.id == "zsh" }

  /** The shell a Space gets when nobody picked one: `sh`, the image's own. */
  @Test
  fun theDefaultIsTheBundledShell() {
    assertEquals("sh", DEFAULT_TERMINAL_SHELL)
    assertEquals(sh, effectiveTerminalShell(DEFAULT_TERMINAL_SHELL, exists = true))
  }

  /** A stored catalog pick whose file is on the disk is the shell that starts. */
  @Test
  fun aStoredPickTheDiskStillHasWins() {
    assertEquals(zsh, effectiveTerminalShell("zsh", exists = true))
  }

  /** A stored pick `apk del` removed since falls back, and the entry's id tells the caller it did. */
  @Test
  fun aStoredPickTheDiskNoLongerHasFallsBack() {
    val effective = effectiveTerminalShell("zsh", exists = false)
    assertEquals(sh, effective)
    assertEquals("/bin/sh", effective.path)
  }

  /** A stored id no catalog holds - a hand edit, or a pick a later version minted - is the same fallback. */
  @Test
  fun aStoredIdOutsideTheCatalogFallsBack() {
    assertEquals(sh, effectiveTerminalShell("fish", exists = true))
  }

  /** The fallback answers even for itself: a missing `sh` means a broken rootfs nothing here repairs. */
  @Test
  fun theDefaultAnswersForItsOwnMissingFile() {
    assertEquals(sh, effectiveTerminalShell("sh", exists = false))
  }
}
