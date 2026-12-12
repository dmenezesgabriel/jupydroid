package com.jupydroid.app.ui.spaces

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.jupydroid.app.theme.Spacing

/**
 * The line's opening, so a screen reader, a test and a flow address the same string whatever
 * names follow it.
 */
internal const val PENDING_RESTORE_PREFIX = "Still to re-add from this Space's update: "

/**
 * What an image replacement still has to re-add, drawn once above the install sections - the place
 * a person looks for the harnesses it is talking about - or why the Space's own record could not be
 * read.
 *
 * A label, not a control: the section's own small text under the section's own spacing, no target,
 * and nothing at all while nothing is pending, which is the ordinary state after a start restored
 * everything ([PendingRestoreViewModel], ADR-0231).
 */
@Composable
internal fun PendingRestoreLine(state: PendingRestoreState) {
  val failure = state.failure
  if (failure != null) {
    Text(
      text = failure,
      modifier = Modifier.padding(top = Spacing.sm),
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.error,
    )
    return
  }
  val names = state.names
  val pending = names.takeIf { it.isNotEmpty() } ?: return
  val listed = pending.joinToString(", ")
  Text(
    text = PENDING_RESTORE_PREFIX + listed,
    modifier = Modifier.padding(top = Spacing.sm),
    style = MaterialTheme.typography.bodySmall,
  )
}
