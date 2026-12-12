package com.jupydroid.app.data.disk

import com.jupydroid.app.domain.model.ExplorerSettings
import com.jupydroid.app.domain.port.ExplorerSettingsRepository
import kotlinx.coroutines.flow.Flow
import java.io.File

/** The file the settings live in, inside [stateDir] - beside the editor's and the terminal's, not merged. */
internal const val EXPLORER_SETTINGS_FILE_NAME = "explorer-settings.json"

/**
 * The app-wide explorer preferences, held in [stateDir] - modelled on
 * [DiskTerminalSettingsRepository] beside it, down to why: `stateDir` is `filesDir`, never the
 * workspace, because the workspace is the kernel's `HOME` and a bookkeeping file there would show
 * up in the explorer's own listing and in an `ls` from a cell.
 *
 * ```
 * DiskExplorerSettingsRepository(context.filesDir)
 * ```
 */
class DiskExplorerSettingsRepository(stateDir: File) : ExplorerSettingsRepository {
  private val store = DiskSettingsStore(
    stateDir = stateDir,
    fileName = EXPLORER_SETTINGS_FILE_NAME,
    serializer = ExplorerSettings.serializer(),
    fallback = ExplorerSettings(),
  )

  override fun observeSettings(): Flow<ExplorerSettings> = store.values()

  override suspend fun update(settings: ExplorerSettings) = store.update(settings)
}
