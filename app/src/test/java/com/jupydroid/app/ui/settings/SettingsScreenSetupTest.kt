package com.jupydroid.app.ui.settings

import com.jupydroid.app.data.fake.FakeAppIconRepository
import com.jupydroid.app.data.fake.FakeEditorSettingsRepository
import com.jupydroid.app.data.fake.FakeThemeSettingsRepository
import com.jupydroid.app.domain.port.AppIconRepository
import com.jupydroid.app.domain.port.EditorSettingsRepository
import com.jupydroid.app.domain.port.ThemeSettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What the Settings screen is built from is one value when the same dependencies are named twice.
 *
 * [SettingsScreen] took seven parameters - four collaborators, one act, the diagnostics view model
 * and its frame's modifier - and the collaborators travel as [SettingsScreenSetup] while the act,
 * the view model and the modifier stay parameters (ADR-0245, ADR-0241).
 *
 * ```
 * SettingsScreen(setup = SettingsScreenSetup(editorSettingsRepository = …, …), …)
 * ```
 */
class SettingsScreenSetupTest {
  @Test
  fun theSameSetupTwiceIsOneValue() {
    val first = setup()
    val second = setup()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** The three repositories are the screen's persisted state. */
  @Test
  fun anotherRepositoryIsAnotherSetup() {
    assertNotEquals(setup(), setup().copy(editorSettingsRepository = FakeEditorSettingsRepository()))
    assertNotEquals(setup(), setup().copy(themeSettingsRepository = FakeThemeSettingsRepository()))
    assertNotEquals(setup(), setup().copy(appIconRepository = FakeAppIconRepository()))
  }

  /** Writes outlive the screen on this scope, so another scope is another dependency set. */
  @Test
  fun anotherApplicationScopeIsAnotherSetup() {
    assertNotEquals(setup(), setup().copy(applicationScope = CoroutineScope(SupervisorJob())))
  }

  private fun setup() = SettingsScreenSetup(
    editorSettingsRepository = editorSettingsRepository,
    themeSettingsRepository = themeSettingsRepository,
    appIconRepository = appIconRepository,
    applicationScope = applicationScope,
  )

  private val editorSettingsRepository: EditorSettingsRepository = FakeEditorSettingsRepository()
  private val themeSettingsRepository: ThemeSettingsRepository = FakeThemeSettingsRepository()
  private val appIconRepository: AppIconRepository = FakeAppIconRepository()
  private val applicationScope = CoroutineScope(SupervisorJob())
}
