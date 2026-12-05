package com.jupydroid.app.ui

import androidx.compose.ui.semantics.SemanticsPropertyReceiver
import androidx.compose.ui.semantics.collapse
import androidx.compose.ui.semantics.expand

/**
 * Announces a row that folds what it heads, so a screen reader offers the action its state leaves -
 * `expanded` while open, `collapsed` while shut (`ui-components`' twistie rows; `RecentsSection`'s
 * heading and `CatalogRowHeader` are the two that wear it).
 *
 * The toggle answers `true` because `collapse`/`expand` take an action that reports whether it ran.
 *
 * ```
 * Modifier.semantics(mergeDescendants = true) { announceToggle(collapsed) { onToggle() } }
 * ```
 */
internal fun SemanticsPropertyReceiver.announceToggle(collapsed: Boolean, onToggle: () -> Unit) {
  val toggle = {
    onToggle()
    true
  }
  when (collapsed) {
    true -> expand { toggle() }
    false -> collapse { toggle() }
  }
}
