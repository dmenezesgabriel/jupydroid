package com.jupydroid.app.data.disk

import com.jupydroid.app.domain.model.LauncherSettings
import com.jupydroid.app.domain.port.LauncherSettingsRepository
import kotlinx.coroutines.flow.Flow
import java.io.File

/** The file the settings live in, inside [stateDir] - beside the explorer's and the theme's, not merged. */
internal const val LAUNCHER_SETTINGS_FILE_NAME = "launcher-settings.json"

/**
 * The app-wide launcher bookkeeping, held in [stateDir] - modelled on
 * [DiskExplorerSettingsRepository] beside it, down to why: `stateDir` is `filesDir`, never the
 * workspace, because the workspace is the kernel's `HOME` and a bookkeeping file there would show
 * up in the explorer's own listing and in an `ls` from a cell.
 *
 * ```
 * DiskLauncherSettingsRepository(context.filesDir)
 * ```
 */
class DiskLauncherSettingsRepository(stateDir: File) : LauncherSettingsRepository {
  private val store = DiskSettingsStore(
    stateDir = stateDir,
    fileName = LAUNCHER_SETTINGS_FILE_NAME,
    serializer = LauncherSettings.serializer(),
    fallback = LauncherSettings(),
  )

  override fun observeSettings(): Flow<LauncherSettings> = store.values()

  override suspend fun update(settings: LauncherSettings) = store.update(settings)
}
