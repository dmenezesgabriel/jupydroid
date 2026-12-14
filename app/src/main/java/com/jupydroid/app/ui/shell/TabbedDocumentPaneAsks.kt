package com.jupydroid.app.ui.shell

import androidx.compose.runtime.Immutable
import androidx.navigation3.runtime.NavKey
import com.jupydroid.app.ShownPanel

/**
 * What one tabbed document pane asks of the shell: its four acts, as one value.
 *
 * [TabbedDocumentPane] took four acts beside its readings and its content slot. They travel as
 * this value, separate from [TabbedDocumentPaneSetup] because a pane is a value while a close, a
 * leave or an open is a call on the shell (ADR-0239, ADR-0241).
 *
 * ```
 * TabbedDocumentPane(setup = …, asks = TabbedDocumentPaneAsks(onCloseTab = { … }, …), content = { … })
 * ```
 */
@Immutable
data class TabbedDocumentPaneAsks(
  /**
   * The one act that empties a main-area slot - `application:close` - shared by the strip's ✕,
   * the one-pane arrow and the Running panel's own close.
   */
  val onCloseTab: (NavKey) -> Unit,
  /**
   * Leaves the workspace for the Spaces list, asking about a dirty document first - what the
   * one-pane strip's "Spaces" control runs.
   */
  val onLeaveWorkspace: () -> Unit = {},
  /** `docmanager:open` on a path - where a Save As's copy opens, recorded in Recents as any open is. */
  val onOpenDocument: (String) -> Unit,
  /** Shows a panel on the side, for a contributed tab moved there - see `moveToSidePanel`. */
  val onShowSidePanel: (ShownPanel) -> Unit = {},
)
