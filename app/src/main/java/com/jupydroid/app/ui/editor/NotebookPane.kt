package com.jupydroid.app.ui.editor

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.jupydroid.app.domain.port.WorkspaceRepository

/**
 * The pane beside the notebook: the document, with workspace images read from beside it.
 *
 * A `Row` rather than a scene of its own, and that is a constraint rather than a preference:
 * `ListDetailSceneStrategy.extraPane()` - what an earlier reading assumed would work - is a separate
 * `NavEntry`, and every entry here owns its own `ViewModelStore`
 * (`docs/architecture/runtime-views.md`), so it could reach neither the notebook's
 * `EditorViewModel` for the headings nor its `listState` to scroll.
 *
 * ```
 * Scaffold(content = { padding -> NotebookPane(padding, documentPath, workspaceRepository, content) })
 * ```
 */
@Composable
internal fun NotebookPane(
  innerPadding: PaddingValues,
  documentPath: String,
  workspaceRepository: WorkspaceRepository,
  content: @Composable RowScope.() -> Unit,
) {
  Row(modifier = Modifier.padding(innerPadding)) {
    // An image in a cell or an output that names a workspace path is read from beside the notebook,
    // wherever it lives now.
    WorkspaceImagesResolved(documentPath, workspaceRepository) { content() }
  }
}
