package com.jupydroid.app.ui.spaces

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTagsAsResourceId
import com.jupydroid.app.domain.model.CatalogEntry
import com.jupydroid.app.domain.model.CatalogPresence
import com.jupydroid.app.domain.model.CatalogVersion
import com.jupydroid.app.theme.Spacing
import com.jupydroid.app.ui.Twistie
import com.jupydroid.app.ui.announceToggle
import com.jupydroid.app.ui.editor.codeTextStyle
import com.jupydroid.app.ui.shell.MINIMUM_TAP_TARGET

/** The harnesses section's tag, for a test and - as a resource id - for a Maestro flow. */
const val SPACE_HARNESSES_TAG = "space-harnesses"

/** The shells section's tag, for a test and - as a resource id - for a Maestro flow. */
const val SPACE_SHELLS_TAG = "space-shells"

/** The tools section's tag, for a test and - as a resource id - for a Maestro flow. */
const val SPACE_TOOLS_TAG = "space-tools"

/**
 * Said once while any install runs: a cold install is measured in tens of seconds
 * (`ChatHarnessInstallProbeDeviceTest`), the section holds the screen on for it, and a stopped
 * run resumes on the next Install because the scripts are idempotent (`apk add`, `npm i -g`,
 * tarball overwrite under `app/src/main/assets/install-scripts/`). Pinned by
 * `SpaceSettingsDialogHarnessesTest.aRunningInstallShowsItsOutputAndSaysToKeepTheAppOpen`.
 */
internal const val INSTALL_KEEP_OPEN_HINT =
  "Keep Jupydroid open while an install runs - it is a download; run Install again to resume where it stopped"

/**
 * One catalog's installables in a stopped Space's Settings - Harnesses, Shells, Tools - one row
 * per catalog entry: the live probe's answer beside the name, an expander that shows what the install
 * adds and the script's exact bytes - the same string [CatalogInstallsViewModel] hands
 * `SpaceShell`, since the port's text is read once into the row's script state
 * (`CatalogInstallsViewModelTest.anInstallRunsTheScriptBytesTheRowShows`).
 *
 * Install is offered only once the probe has answered that the entry is missing or unusable -
 * while the probe runs, or when it could not answer at all, there is nothing honest to install
 * over. An entry the probe finds installed offers nothing, and neither does one the image ships
 * ([CatalogEntry.installable]): there is no script to run for it.
 *
 * ```
 * CatalogInstallsSection("Harnesses", SPACE_HARNESSES_TAG, harnessesState, viewModel::install)
 * ```
 */
@Composable
internal fun CatalogInstallsSection(
  title: String,
  tag: String,
  state: CatalogInstallsState,
  onInstall: (CatalogEntry) -> Unit,
) {
  val installing = state.rows.any { it.install is CatalogInstallState.Running }
  Column(
    Modifier
      .padding(top = Spacing.sm)
      .then(Modifier.keepScreenOn().takeIf { installing } ?: Modifier)
      .semantics { testTagsAsResourceId = true }
      .testTag(tag),
  ) {
    Text(title, style = MaterialTheme.typography.labelLarge)
    if (installing) Text(INSTALL_KEEP_OPEN_HINT, style = MaterialTheme.typography.bodySmall)
    state.rows.forEach { CatalogRow(it, onInstall) }
  }
}

@Composable
private fun CatalogRow(row: CatalogRowState, onInstall: (CatalogEntry) -> Unit) {
  var expanded by rememberSaveable { mutableStateOf(false) }
  Column(Modifier.padding(top = Spacing.xs)) {
    CatalogRowHeader(row, expanded, onToggle = { expanded = !expanded })
    if (expanded) CatalogDetails(row)
    CatalogInstallArea(row, onInstall)
  }
}

/**
 * The row's always-visible line: twistie, name, probe answer. One merged node with the expand and
 * collapse actions, the shape `app/src/main/java/com/jupydroid/app/ui/explorer/RecentsSection.kt`'s
 * heading keeps, so a flow has one string to address it by.
 */
@Composable
private fun CatalogRowHeader(row: CatalogRowState, expanded: Boolean, onToggle: () -> Unit) {
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .heightIn(min = MINIMUM_TAP_TARGET)
      .semantics(mergeDescendants = true) {
        role = Role.Button
        stateDescription = EXPANDED.takeIf { expanded } ?: COLLAPSED
        announceToggle(collapsed = !expanded, onToggle = onToggle)
      }
      .clickable(onClick = onToggle),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Twistie(collapsed = !expanded, labelSize = MaterialTheme.typography.bodyMedium.fontSize)
    Text(
      text = row.entry.name,
      style = MaterialTheme.typography.bodyMedium,
      modifier = Modifier.weight(1f).padding(start = Spacing.sm),
    )
    Text(
      text = probeLabel(row),
      style = MaterialTheme.typography.bodySmall,
      color = probeColor(row.probe),
    )
  }
}

/** What the probe said, in its own words where it could not answer - the port's message verbatim. */
private fun probeLabel(row: CatalogRowState): String = when (val probe = row.probe) {
  CatalogProbeState.Probing -> PROBING_LABEL
  is CatalogProbeState.Answered -> presenceLabel(row.entry, probe.presence)
  is CatalogProbeState.Failed -> probe.message
}

private fun presenceLabel(entry: CatalogEntry, presence: CatalogPresence): String = when (presence) {
  CatalogPresence.NotInstalled -> NOT_INSTALLED_LABEL
  is CatalogPresence.Installed -> presence.version?.let { "$INSTALLED_LABEL · $it" } ?: INSTALLED_LABEL
  is CatalogPresence.Incompatible -> incompatibleLabel(entry, presence.version)
}

/**
 * An incompatible entry still runs, but the consumer's own check would refuse it, so the row
 * names whose check fails - [CatalogEntry.consumerName] - rather than repeating the version as
 * if all were well.
 */
private fun incompatibleLabel(entry: CatalogEntry, version: CatalogVersion?): String {
  val installed = version ?: return "Installed, but ${entry.consumerName} cannot read its version"
  return "$INSTALLED_LABEL · $installed - not a version ${entry.consumerName} accepts"
}

@Composable
private fun probeColor(probe: CatalogProbeState): Color {
  val unusable = probe is CatalogProbeState.Failed ||
    (probe is CatalogProbeState.Answered && probe.presence is CatalogPresence.Incompatible)
  if (unusable) return MaterialTheme.colorScheme.error
  return MaterialTheme.colorScheme.onSurfaceVariant
}

/**
 * The expander's body: what the install adds, then the script's bytes in the startup script's own
 * monospace - selectable, so a person can compare or copy them. Expanding runs nothing; the
 * script only ever runs through Install.
 */
@Composable
private fun CatalogDetails(row: CatalogRowState) {
  Column(Modifier.padding(top = Spacing.xs)) {
    Text(row.entry.whatItAdds, style = MaterialTheme.typography.bodySmall)
    ScriptDetails(row.script)
  }
}

/** The install script as the row's expander shows it: reading, not offered, refused, or its bytes. */
@Composable
private fun ScriptDetails(script: CatalogScriptState) {
  when (script) {
    CatalogScriptState.Loading -> Text(READING_SCRIPT_LABEL, style = MaterialTheme.typography.bodySmall)
    CatalogScriptState.NotOffered -> Unit
    is CatalogScriptState.Failed -> Text(
      script.message,
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.error,
    )
    is CatalogScriptState.Ready -> ReadyScript(script.text)
  }
}

/** The script itself, selectable so a person can compare or copy it. */
@Composable
private fun ReadyScript(text: String) {
  Text(INSTALL_SCRIPT_LABEL, style = MaterialTheme.typography.labelMedium)
  SelectionContainer { Text(text, style = codeTextStyle()) }
}

private const val PROBING_LABEL = "Checking…"
private const val NOT_INSTALLED_LABEL = "Not installed"
private const val INSTALLED_LABEL = "Installed"
private const val READING_SCRIPT_LABEL = "Reading the install script…"
private const val INSTALL_SCRIPT_LABEL = "Install script"
private const val EXPANDED = "Expanded"
private const val COLLAPSED = "Collapsed"
