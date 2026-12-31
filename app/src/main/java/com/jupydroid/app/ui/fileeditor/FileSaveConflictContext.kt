package com.jupydroid.app.ui.fileeditor

import com.jupydroid.app.domain.port.WorkspaceRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex

/**
 * The file editor's state, scope, repository, live path and write lock - what [FileSaveConflict]
 * reads and writes when the file changed on disk.
 *
 * ```
 * val conflict = FileSaveConflict(
 *   FileSaveConflictContext(uiState, scope, repository, { livePath }, writes.lock),
 *   saveOver, dropOwedWrite, adopt, held,
 * )
 * ```
 */
class FileSaveConflictContext(
  val uiState: MutableStateFlow<FileEditorUiState>,
  val scope: CoroutineScope,
  val repository: WorkspaceRepository,
  /** Asked for rather than captured: a rename moves the file while the document carries on. */
  val filePath: () -> String,
  /** The ViewModel's own write lock, so a revert never lands in the middle of a save. */
  val writes: Mutex,
)
