package com.jupydroid.app.ui.shell

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.Dp
import com.jupydroid.app.OpenDocument

/**
 * What one main-area tab draws: its glyph, its live label, its document and its tab state, as one
 * value.
 *
 * [MainAreaTab] took twenty parameters - these nine, its ten acts and its modifier - and the
 * readings are one value so two reads of the same tab compare equal and Compose skips it
 * (ADR-0245). The acts travel as [MainAreaTabAsks].
 *
 * ```
 * MainAreaTab(reading = MainAreaTabReading(icon = glyph, title = "notes.ipynb", …), asks = …)
 * ```
 */
@Immutable
data class MainAreaTabReading(
  /** `title.icon` - see [tabIcon]. */
  val icon: ImageVector,
  /** `title.label`, resolved from the live document path or the terminal's OSC title. */
  val title: String,
  /** The open document behind the tab, or null for a kind that registers none. */
  val document: OpenDocument?,
  /** Whether this is the current tab, which decides the brand line and the active fill. */
  val active: Boolean,
  /** Whether the tab carries a close button - the lone launcher earns none. */
  val closable: Boolean,
  /** Whether `docmanager:rename` exists for this tab's kind. */
  val renameable: Boolean,
  /** The width the strip gives this tab before its share is floored. */
  val width: Dp,
  /** `closeOtherTabs.isEnabled`: a second tab exists. */
  val canCloseOthers: Boolean,
  /** `closeRightTabs.isEnabled`: a tab exists after this one. */
  val canCloseRight: Boolean,
)
