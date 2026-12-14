package com.jupydroid.app.ui.shell

import androidx.compose.runtime.Immutable
import androidx.navigation3.runtime.NavKey
import com.jupydroid.app.OpenDocument
import com.jupydroid.app.ShownPanel

/**
 * What one tab strip asks of the shell: its nine acts, as one value.
 *
 * [MainAreaTabStrip] took nine acts beside its readings. They travel as this value, separate from
 * [MainAreaTabStripReading] because a strip is a value while a close, a rename or a move is a call
 * on the shell (ADR-0239, ADR-0240).
 *
 * ```
 * MainAreaTabStrip(reading = …, asks = MainAreaTabStripAsks(onCloseTab = { … }, …))
 * ```
 */
@Immutable
data class MainAreaTabStripAsks(
  /** Leaves a main-area slot through the dirty gate. */
  val onCloseTab: (NavKey) -> Unit,
  /** Leaves the workspace for the Spaces list, asking about a dirty document first. */
  val onLeaveWorkspace: () -> Unit,
  /** Shows a panel on the side, for a contributed tab moved there. */
  val onShowSidePanel: (ShownPanel) -> Unit,
  /** `docmanager:rename` on a tab. */
  val onRenameTab: (NavKey) -> Unit,
  /** `docmanager:save-as` on a tab, shared with the document's own shortcut. */
  val onSaveTabAs: (NavKey) -> Unit,
  /** `docmanager:restore-checkpoint` on a tab. */
  val onRevertTab: (NavKey) -> Unit,
  /** `docmanager:duplicate` on a tab. */
  val onDuplicateTab: (NavKey) -> Unit,
  /** `docmanager:delete` on a tab. */
  val onDeleteTab: (NavKey) -> Unit,
  /** Where a document's checkpoint is made after the strip's Save. */
  val onSaved: (OpenDocument) -> Unit,
)
