package com.jupydroid.app.ui.shell

import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.isSpecified

/**
 * The width a panel is drawn at: [width] when the case states one, the host's own otherwise.
 *
 * `requiredWidth` must not be built for an unconstrained case - `Dp.Unspecified` is not a width a
 * layout can require - so the choice is a guard rather than a `takeIf` over the built modifier.
 */
internal fun panelWidthModifier(width: Dp): Modifier {
  if (!width.isSpecified) return Modifier
  return Modifier.requiredWidth(width)
}
