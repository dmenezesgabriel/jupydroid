package com.jupydroid.app.ui.explorer

import androidx.compose.runtime.Immutable
import com.jupydroid.app.domain.model.WorkspaceEntry

/**
 * What a row asks the list it is drawn in: open the entry, rename it, delete it. Each act takes the
 * entry, so one value serves every row the list draws and each row names its own (ADR-0246).
 *
 * ```
 * EntryRowAsks(
 *   onOpen = { entry -> viewModel.open(entry, onOpenFile) },
 *   onRename = { entry -> renaming = entry },
 *   onDelete = { entry -> deleting = entry },
 * )
 * ```
 */
@Immutable
internal data class EntryRowAsks(
  val onOpen: (WorkspaceEntry) -> Unit,
  val onRename: (WorkspaceEntry) -> Unit,
  val onDelete: (WorkspaceEntry) -> Unit,
)
