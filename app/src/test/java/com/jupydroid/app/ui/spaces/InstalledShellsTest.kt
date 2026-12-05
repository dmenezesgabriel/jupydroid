package com.jupydroid.app.ui.spaces

import com.jupydroid.app.domain.model.CatalogPresence
import com.jupydroid.app.domain.model.TERMINAL_SHELL_CATALOG
import com.jupydroid.app.domain.model.TerminalShell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The derivation behind the dialog's terminal-shell field: only probe-answered Installed rows are
 * choices, and any probe still out reads as "not read yet" so the field stays disabled.
 */
class InstalledShellsTest {
  private val sh = TERMINAL_SHELL_CATALOG.first { it.id == "sh" }
  private val zsh = TERMINAL_SHELL_CATALOG.first { it.id == "zsh" }

  private fun row(shell: TerminalShell, probe: CatalogProbeState) = CatalogRowState(shell, probe = probe)

  private fun answeredInstalled() = CatalogProbeState.Answered(CatalogPresence.Installed(null))

  /** Every row still probing is a read in flight: the field gets no list to show. */
  @Test
  fun probesStillOutReadAsUnread() {
    val state = CatalogInstallsState(listOf(row(sh, CatalogProbeState.Probing), row(zsh, answeredInstalled())))

    assertNull(installedShells(state))
  }

  /** `sh` answered Installed and `zsh` did not - only `sh` is a choice, in catalog order. */
  @Test
  fun onlyInstalledAnswersAreChoices() {
    val state = CatalogInstallsState(
      listOf(
        row(sh, answeredInstalled()),
        row(zsh, CatalogProbeState.Answered(CatalogPresence.NotInstalled)),
      ),
    )

    assertEquals(listOf(sh), installedShells(state))
  }

  /** A probe that could not answer counts as read - its shell is simply not offered. */
  @Test
  fun aFailedProbeOffersNothingButTheReadIsDone() {
    val state = CatalogInstallsState(
      listOf(
        row(sh, answeredInstalled()),
        row(zsh, CatalogProbeState.Failed("proot refused 'space-1'")),
      ),
    )

    assertEquals(listOf(sh), installedShells(state))
  }
}
