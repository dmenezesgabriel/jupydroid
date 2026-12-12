package com.jupydroid.app.data.disk

import com.jupydroid.app.domain.model.TerminalSettings
import com.jupydroid.app.domain.port.TerminalSettingsRepository
import kotlinx.coroutines.flow.Flow
import java.io.File

/** The file the settings live in, inside [stateDir] - beside [EDITOR_SETTINGS_FILE_NAME], not merged with it. */
internal const val TERMINAL_SETTINGS_FILE_NAME = "terminal-settings.json"

/**
 * The app-wide terminal preferences, held in [stateDir] - modelled on [DiskEditorSettingsRepository]
 * beside it, down to why: `stateDir` is `filesDir`, never the workspace, because the workspace is
 * the kernel's `HOME` and a bookkeeping file there would show up in the explorer's own listing and
 * in an `ls` from a cell.
 *
 * ```
 * DiskTerminalSettingsRepository(context.filesDir)
 * ```
 */
class DiskTerminalSettingsRepository(stateDir: File) : TerminalSettingsRepository {
  private val store = DiskSettingsStore(
    stateDir = stateDir,
    fileName = TERMINAL_SETTINGS_FILE_NAME,
    serializer = TerminalSettings.serializer(),
    fallback = TerminalSettings(),
  )

  override fun observeSettings(): Flow<TerminalSettings> = store.values()

  override suspend fun update(settings: TerminalSettings) = store.update(settings)
}
