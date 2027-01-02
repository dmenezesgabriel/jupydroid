package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.port.NotebookRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex

/**
 * The editor's state, scope, repository, live notebook id and write lock - what
 * [NotebookSaveConflict] reads and writes when the notebook changed on disk.
 *
 * ```
 * val conflict = NotebookSaveConflict(
 *   NotebookSaveConflictContext(uiState, scope, repository, { liveNotebookId }, writes),
 *   saveOver, dropOwedWrite, adopt, held,
 * )
 * ```
 */
class NotebookSaveConflictContext(
  val uiState: MutableStateFlow<EditorUiState>,
  val scope: CoroutineScope,
  val repository: NotebookRepository,
  /** Asked for rather than captured: a rename moves the file while the notebook carries on. */
  val notebookId: () -> String,
  /** The ViewModel's own write lock, so a revert never lands in the middle of a save. */
  val writes: Mutex,
)
