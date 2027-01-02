package com.jupydroid.app.ui.spaces

import com.jupydroid.app.domain.model.KernelSpec
import com.jupydroid.app.domain.model.PythonEnvironment
import com.jupydroid.app.domain.model.SpaceConfig
import com.jupydroid.app.domain.model.TERMINAL_SHELL_CATALOG
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.time.Instant

/**
 * What one Space's settings dialog draws is one value when the same state is read twice.
 *
 * [SpaceSettingsDialog] took fifteen parameters - these nine readings and its six acts - and the
 * readings travel as [SpaceSettingsDialogReading] while the acts stay parameters (ADR-0245).
 *
 * ```
 * SpaceSettingsDialog(reading = SpaceSettingsDialogReading(space = space, …), asks = …)
 * ```
 */
class SpaceSettingsDialogReadingTest {
  @Test
  fun theSameReadingTwiceIsOneValue() {
    val first = reading

    assertEquals(first, reading)
    assertEquals(first.hashCode(), reading.hashCode())
  }

  /** The Space whose record is edited, and the port refusal shown above it, are part of the reading. */
  @Test
  fun anotherSpaceOrRefusalIsAnotherReading() {
    assertNotEquals(reading, reading.copy(space = space.copy(name = "Dissertation")))
    assertNotEquals(reading, reading.copy(refusal = "another refusal"))
  }

  /** The environments and the kernel choices are what the two selectors list. */
  @Test
  fun anotherEnvironmentOrKernelChoiceListIsAnotherReading() {
    assertNotEquals(reading, reading.copy(environments = emptyList()))
    assertNotEquals(reading, reading.copy(kernelChoices = emptyList()))
  }

  /** Each install catalog and its choice list is drawn by its own section of the dialog. */
  @Test
  fun anotherCatalogOrShellChoiceListIsAnotherReading() {
    assertNotEquals(reading, reading.copy(harnesses = null))
    assertNotEquals(reading, reading.copy(shellChoices = emptyList()))
    assertNotEquals(reading, reading.copy(shells = null))
    assertNotEquals(reading, reading.copy(tools = null))
  }

  /** What an image replacement still has to re-add is drawn above the install sections. */
  @Test
  fun anotherPendingRestoreIsAnotherReading() {
    assertNotEquals(reading, reading.copy(restorePending = PendingRestoreState(names = listOf("claude"))))
  }

  private val space = SpaceConfig(id = "space-1", name = "Thesis", created = Instant.EPOCH)
  private val reading = SpaceSettingsDialogReading(
    space = space,
    environments = listOf(PythonEnvironment("envs/stats", hasIpykernel = true)),
    kernelChoices = listOf(KernelSpec("python3", "Python 3", "python3")),
    refusal = "port refused the change",
    harnesses = CatalogInstallsState(emptyList()),
    shellChoices = listOf(TERMINAL_SHELL_CATALOG.first()),
    shells = CatalogInstallsState(emptyList()),
    tools = CatalogInstallsState(emptyList()),
    restorePending = PendingRestoreState(),
  )
}
