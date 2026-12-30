package com.jupydroid.app.ui.shell

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * What one running row draws: the five readings [RunningRow] is told, as one value.
 *
 * [RunningRow] was told seven things - these five and its two acts - and the readings are one
 * value so two reads of the same row compare equal and Compose skips the row (ADR-0245). The acts
 * stay parameters because they are calls on the row rather than readings of it.
 *
 * ```
 * RunningRow(reading = RunningRowReading(label = "notes.ipynb", …), onOpen = …, onShutdown = …)
 * ```
 */
@Immutable
internal data class RunningRowReading(
  /** The row's glyph - the tab's own or the kind of session it names. */
  val icon: ImageVector,
  /** What the row says beside its glyph. */
  val label: String,
  /** The `(kernelId)` detail a session row carries, or null when it carries none. */
  val detail: String?,
  /** The section-qualified name of the tap that opens the row. */
  val openDescription: String,
  /** The section-qualified name of the control that ends it. */
  val shutdownDescription: String,
)
