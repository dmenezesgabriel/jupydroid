package com.jupydroid.app.data.disk

import com.jupydroid.app.domain.model.EditorSettings
import com.jupydroid.app.domain.port.EditorSettingsRepository
import kotlinx.coroutines.flow.Flow
import java.io.File

/** The file the settings live in, inside [stateDir] - beside [RECENTS_FILE_NAME], not merged with it. */
internal const val EDITOR_SETTINGS_FILE_NAME = "editor-settings.json"

/**
 * The app-wide editor preferences, held in [stateDir] - modelled on [DiskRecentDocumentsRepository]
 * beside it, down to why: `stateDir` is `filesDir`, never the workspace, because the workspace is
 * the kernel's `HOME` and a bookkeeping file there would show up in the explorer's own listing and
 * in an `ls` from a cell.
 *
 * ```
 * DiskEditorSettingsRepository(context.filesDir)
 * ```
 */
class DiskEditorSettingsRepository(stateDir: File) : EditorSettingsRepository {
  private val store = DiskSettingsStore(
    stateDir = stateDir,
    fileName = EDITOR_SETTINGS_FILE_NAME,
    serializer = EditorSettings.serializer(),
    fallback = EditorSettings(),
  )

  override fun observeSettings(): Flow<EditorSettings> = store.values()

  override suspend fun update(settings: EditorSettings) = store.update(settings)
}
