package com.jupydroid.app.ui.shell

import androidx.compose.runtime.Immutable

/**
 * What one main-area tab asks of the shell: its ten acts, as one value.
 *
 * [MainAreaTab] took ten acts beside its readings and its modifier. They travel as this value,
 * separate from [MainAreaTabReading] because a tab is a value while a tap or a close is a call on
 * the shell (ADR-0245, ADR-0246). [onMoveToSidePanel] is nullable: only a contributed tab gives a
 * side panel to move to.
 *
 * ```
 * MainAreaTab(reading = …, asks = MainAreaTabAsks(onActivate = { … }, …))
 * ```
 */
@Immutable
data class MainAreaTabAsks(
  /** Makes this tab the current one without reordering the row. */
  val onActivate: () -> Unit,
  /** Closes the tab through the dirty gate. */
  val onClose: () -> Unit,
  /** `application:close-other-tabs` - the close gate still asks for each dirty sibling. */
  val onCloseOthers: () -> Unit,
  /** `application:close-right-tabs` - the close gate still asks for each dirty sibling. */
  val onCloseRight: () -> Unit,
  /** `docmanager:rename`, for a tab that has a path. */
  val onRename: () -> Unit,
  /** `docmanager:save-as` - the tab's own Save As… row. */
  val onSaveAs: () -> Unit,
  /** `docmanager:restore-checkpoint`. */
  val onRevert: () -> Unit,
  /** `docmanager:duplicate`. */
  val onDuplicate: () -> Unit,
  /** `docmanager:delete`. */
  val onDelete: () -> Unit,
  /** `moveChat` from the main area, or the default null for a tab with no side panel. */
  val onMoveToSidePanel: (() -> Unit)? = null,
)
