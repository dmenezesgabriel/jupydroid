package com.jupydroid.app.ui.spaces

import com.jupydroid.app.domain.model.SpaceConfig
import com.jupydroid.app.ui.byteSizeText
import com.jupydroid.app.ui.relativeTime
import java.time.Instant

/** What separates the three facts a row's id line carries. */
private const val META_SEPARATOR = " · "

/**
 * What a Space's row says under its name: its id, its age against [now], and - once the disk has
 * answered - how big its tree is. The id stays first because two Spaces may share a name, and the
 * figure is last because it is the reading that arrives after the row is drawn.
 *
 * ```
 * spaceMetaLine(space, now, sizeBytes = null)          // "space-1 · 4d ago"
 * spaceMetaLine(space, now, sizeBytes = 1L shl 30)     // "space-1 · 4d ago · 1.0 GB"
 * ```
 */
internal fun spaceMetaLine(space: SpaceConfig, now: Instant, sizeBytes: Long?): String {
  val idAndAge = space.id + META_SEPARATOR + relativeTime(space.created, now)
  if (sizeBytes == null) return idAndAge
  return idAndAge + META_SEPARATOR + byteSizeText(sizeBytes)
}
