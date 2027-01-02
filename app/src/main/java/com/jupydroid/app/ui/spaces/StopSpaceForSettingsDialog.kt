package com.jupydroid.app.ui.spaces

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import com.jupydroid.extension.api.FocusRingTextButton
import com.jupydroid.extension.api.MarginedAlertDialog

/**
 * Asks before "Open Space Settings" stops a running Space, because stopping it ends its running
 * kernels and terminal sessions and the dirty-document gate only protects unsaved files.
 *
 * Worded around the Space's name, with the stop act named as the button the answer performs and
 * drawn in the error colour as Delete is, Cancel as the dismiss choice.
 *
 * ```
 * StopSpaceForSettingsDialog(
 *   spaceName = space.name,
 *   onStop = { leaveAndOpenSettings() },
 *   onDismiss = { pendingStop = null },
 * )
 * ```
 */
@Composable
internal fun StopSpaceForSettingsDialog(spaceName: String, onStop: () -> Unit, onDismiss: () -> Unit) {
  MarginedAlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Stop $spaceName to open its Settings?") },
    text = { Text("Running kernels and terminals in this Space will end.") },
    confirmButton = {
      FocusRingTextButton(onClick = onStop) {
        Text("Stop and open Settings", color = MaterialTheme.colorScheme.error)
      }
    },
    dismissButton = { FocusRingTextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}
