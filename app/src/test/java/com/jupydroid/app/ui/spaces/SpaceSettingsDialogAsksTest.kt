package com.jupydroid.app.ui.spaces

import com.jupydroid.app.domain.model.CatalogEntry
import com.jupydroid.app.domain.model.SpaceSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What one Space's settings dialog asks its caller is one value, and the acts it does not wire are
 * one value too.
 *
 * [SpaceSettingsDialog] took five acts beside its reading. They travel as
 * [SpaceSettingsDialogAsks], separate from [SpaceSettingsDialogReading] because a new reading does
 * not arrive with a new act (ADR-0245, ADR-0246).
 *
 * ```
 * SpaceSettingsDialog(reading = …, asks = SpaceSettingsDialogAsks(onSave = { … }, onDismiss = { … }))
 * ```
 */
class SpaceSettingsDialogAsksTest {
  @Test
  fun theSameActsTwiceAreOneValue() {
    val first = asks()
    val second = asks()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** The three install and register acts default to one no-op value at every construction. */
  @Test
  fun theActsNoCallerGaveAreTheSameValueEveryTime() {
    assertEquals(requiredOnly(), requiredOnly())
  }

  /** Every act a caller wires is a fact of its own, not something the holder averages away. */
  @Test
  fun everyActIsInTheOneValue() {
    assertNotEquals(asks(), asks(onSave = { _: SpaceSettings -> }))
    assertNotEquals(asks(), asks(onDismiss = {}))
    assertNotEquals(asks(), asks(onRegister = { _: String -> }))
    assertNotEquals(asks(), asks(onHarnessInstall = { _: CatalogEntry -> }))
    assertNotEquals(asks(), asks(onShellInstall = { _: CatalogEntry -> }))
  }

  /**
   * The failure mode ADR-0245 predicted, pinned: an act built on the spot is a fresh instance at
   * every call, so a holder around one never compares equal.
   */
  @Test
  fun anActBuiltOnTheSpotIsNotTheSameValue() {
    assertNotEquals(asks(onRegister = {}), asks(onRegister = {}))
  }

  private fun asks(
    onSave: (SpaceSettings) -> Unit = this.onSave,
    onDismiss: () -> Unit = this.onDismiss,
    onRegister: (String) -> Unit = this.onRegister,
    onHarnessInstall: (CatalogEntry) -> Unit = this.onHarnessInstall,
    onShellInstall: (CatalogEntry) -> Unit = this.onShellInstall,
  ) = SpaceSettingsDialogAsks(
    onSave = onSave,
    onDismiss = onDismiss,
    onRegister = onRegister,
    onHarnessInstall = onHarnessInstall,
    onShellInstall = onShellInstall,
  )

  private fun requiredOnly() = SpaceSettingsDialogAsks(onSave = onSave, onDismiss = onDismiss)

  private val onSave: (SpaceSettings) -> Unit = {}
  private val onDismiss: () -> Unit = {}
  private val onRegister: (String) -> Unit = {}
  private val onHarnessInstall: (CatalogEntry) -> Unit = {}
  private val onShellInstall: (CatalogEntry) -> Unit = {}
}
