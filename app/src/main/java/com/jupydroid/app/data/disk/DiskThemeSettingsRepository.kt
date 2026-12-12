package com.jupydroid.app.data.disk

import com.jupydroid.app.domain.model.ThemeSettings
import com.jupydroid.app.domain.port.ThemeSettingsRepository
import kotlinx.coroutines.flow.Flow
import java.io.File

/** The file the settings live in, inside [stateDir] - beside the editor's, the terminal's and the explorer's. */
internal const val THEME_SETTINGS_FILE_NAME = "theme-settings.json"

/**
 * The app-wide theme preference, held in [stateDir] - modelled on [DiskExplorerSettingsRepository]
 * beside it, down to why: `stateDir` is `filesDir`, never the workspace, because the workspace is
 * the kernel's `HOME` and a bookkeeping file there would show up in the explorer's own listing and
 * in an `ls` from a cell.
 *
 * ```
 * DiskThemeSettingsRepository(context.filesDir)
 * ```
 */
class DiskThemeSettingsRepository(stateDir: File) : ThemeSettingsRepository {
  private val store = DiskSettingsStore(
    stateDir = stateDir,
    fileName = THEME_SETTINGS_FILE_NAME,
    serializer = ThemeSettings.serializer(),
    fallback = ThemeSettings(),
  )

  override fun observeSettings(): Flow<ThemeSettings> = store.values()

  override suspend fun update(settings: ThemeSettings) = store.update(settings)
}
