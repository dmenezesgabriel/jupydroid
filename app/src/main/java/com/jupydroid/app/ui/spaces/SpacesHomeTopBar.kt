package com.jupydroid.app.ui.spaces

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.jupydroid.extension.api.FocusRingIconButton

/** The list's bar: its title, and the `+` that names a new Space. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SpacesTopBar(busy: Boolean, onCreateSpace: () -> Unit) {
  TopAppBar(
    title = { Text(SPACES_TITLE, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    actions = { NewSpaceButton(enabled = !busy, onClick = onCreateSpace) },
  )
}

@Composable
private fun NewSpaceButton(enabled: Boolean, onClick: () -> Unit) {
  FocusRingIconButton(onClick = onClick, enabled = enabled) {
    Icon(Icons.Filled.Add, contentDescription = NEW_SPACE)
  }
}

/**
 * The act's progress, determinate while it can say how far it is - a create's copy reports its
 * fraction (`SpaceRepository.create`); rename and delete land in milliseconds and report nothing.
 */
@Composable
internal fun SpacesProgress(progress: Float?, visible: Boolean) {
  if (!visible) return
  if (progress == null) {
    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().semantics { contentDescription = SPACES_BUSY })
    return
  }
  LinearProgressIndicator(
    progress = { progress },
    modifier = Modifier.fillMaxWidth().semantics { contentDescription = SPACES_BUSY },
  )
}

/** The screen's title. */
private const val SPACES_TITLE = "Spaces"

/** The add action's accessible name, and the heading of the dialog it opens. */
internal const val NEW_SPACE = "New Space"

/** The bar's accessible name: a progress indicator carries no text of its own to find it by. */
internal const val SPACES_BUSY = "Working on Spaces"
