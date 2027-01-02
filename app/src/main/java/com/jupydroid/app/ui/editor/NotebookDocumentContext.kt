package com.jupydroid.app.ui.editor

import com.jupydroid.app.DocumentOpening
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow

/**
 * The open notebook's state, scope, save, live id, disk re-read and opening - the document-half
 * collaborators [NotebookDocument] answers with.
 *
 * ```
 * val document = NotebookDocument(
 *   NotebookDocumentContext(scope, uiState, save, { notebookId }, reread, opening),
 *   repository,
 * ) { saved() }
 * ```
 */
class NotebookDocumentContext(
  val scope: CoroutineScope,
  val uiState: MutableStateFlow<EditorUiState>,
  val save: DocumentAutosave,
  val notebookId: () -> String,
  /** The disk's version read back over the cells - [NotebookSaveConflict.revert], the one re-read. */
  val reread: () -> Unit,
  /** Where the editor's tab opened it - unlike the live path, it stays put through a rename. */
  val openedAs: DocumentOpening,
)
