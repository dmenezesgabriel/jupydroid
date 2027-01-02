package com.jupydroid.extensions.ai.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.jupydroid.extension.api.focusRing

/** The empty state's heading, for the panel and the tests that read it. */
internal const val NO_HARNESS_TITLE = "No chat harness installed"

/** Why the composer is disabled, and where the harness installs. */
internal const val NO_HARNESS_EXPLANATION =
  "This Space has no ACP harness, so there is no agent to answer. Install one in Space Settings under " +
    "Harnesses, then run the Space again."

/** The one action in [NoHarnessEmptyState], named for a screen reader and a flow. */
internal const val OPEN_SPACE_SETTINGS = "Open Space Settings"

/** The action's tag, for a test and - as a resource id - for a Maestro flow. */
internal const val NO_HARNESS_SETTINGS_TAG = "chat-no-harness-settings"

/** The state's own tag, for a test that asserts the state is absent when a harness is listed. */
internal const val NO_HARNESS_TAG = "chat-no-harness"

/**
 * The empty state of an open chat whose Space lists no agent persona: what is wrong, what to do
 * about it, and a button that leaves for that Space's harness installer at Space Settings →
 * Harnesses. The composer stays where the panel always draws it; this fills the body above it.
 *
 * ```
 * NoHarnessEmptyState(onOpenSpaceSettings = { host.harnessInstaller.open() }, modifier = Modifier.weight(1f))
 * ```
 */
@Composable
internal fun NoHarnessEmptyState(onOpenSpaceSettings: () -> Unit, modifier: Modifier = Modifier) {
  val wide = modifier.fillMaxWidth()
  val padded = wide.padding(16.dp)
  Column(
    modifier = padded.testTag(NO_HARNESS_TAG),
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    Text(
      NO_HARNESS_TITLE,
      style = MaterialTheme.typography.titleMedium,
      textAlign = TextAlign.Center,
    )
    Text(
      NO_HARNESS_EXPLANATION,
      style = MaterialTheme.typography.bodyMedium,
      textAlign = TextAlign.Center,
      modifier = Modifier.padding(top = 8.dp),
    )
    OutlinedButton(
      onClick = onOpenSpaceSettings,
      modifier = Modifier
        .padding(top = 12.dp)
        .heightIn(min = 48.dp)
        .focusRing()
        .semantics { testTagsAsResourceId = true }
        .testTag(NO_HARNESS_SETTINGS_TAG),
    ) {
      Text(OPEN_SPACE_SETTINGS)
    }
  }
}
