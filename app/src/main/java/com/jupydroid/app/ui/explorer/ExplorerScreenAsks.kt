package com.jupydroid.app.ui.explorer

import androidx.compose.runtime.Immutable
import com.jupydroid.app.domain.model.WorkspaceEntry

/**
 * What the browser asks its caller: the document a row opens, the document a recent opens, and what
 * it reports back about navigation.
 *
 * The acts [ExplorerScreen] took as parameters travel as one value, so the caller names one holder
 * rather than six functions. An act left out is an inert default, so a caller that does not care
 * about recents or the directory it shows does not have to say so (ADR-0246).
 *
 * ```
 * ExplorerScreenAsks(onOpenFile = { file -> openDocument(file.path) }, onOpenRecent = openDocument)
 * ```
 */
@Immutable
data class ExplorerScreenAsks(
  /** A row opened as a document. Both a row and the browser's own menus reach it through the list. */
  val onOpenFile: (WorkspaceEntry) -> Unit,
  /** A recent document opened. A folder recent moves the browser instead and never reaches here. */
  val onOpenRecent: (String) -> Unit = {},
  /**
   * The request has been acted on, so it is not replayed on the next recomposition.
   */
  val onBrowseRequestHandled: () -> Unit = {},
  /**
   * Reports the directory this screen is showing, every time it changes - the launcher's `cwd`, which
   * the reference keeps live (`ILauncher.cwd` is bound to the filebrowser's path), held by the
   * navigation above both entries since neither can reach the other's ViewModel.
   */
  val onBrowsedDirectory: (String) -> Unit = {},
  /**
   * How to leave, or null when there is nowhere to leave to. Recents pushes the explorer today and the
   * explorer becomes the root once Recents is a section of it; the arrow follows that rather than being
   * drawn unconditionally.
   */
  val onBack: (() -> Unit)? = null,
)
