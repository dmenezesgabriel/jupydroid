package com.jupydroid.app.ui.spaces

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.jupydroid.app.domain.model.CatalogEntry
import com.jupydroid.app.domain.model.CatalogPresence
import com.jupydroid.app.theme.Spacing
import com.jupydroid.app.ui.editor.codeTextStyle
import com.jupydroid.extension.api.FocusRingTextButton

/** Install's accessible name on [name]'s row, for a test and a Maestro flow. */
internal fun installLabel(name: String): String = "Install $name"

/**
 * Where a catalog row's install stands: the offer, the run's streamed tail, or how it failed -
 * with Install back for a retry, since the scripts are idempotent and a re-run resumes.
 * `CatalogInstallsSection` draws it under every row, expanded or not, so a run's output is never
 * hidden behind the expander.
 */
@Composable
internal fun CatalogInstallArea(row: CatalogRowState, onInstall: (CatalogEntry) -> Unit) {
  when (val install = row.install) {
    CatalogInstallState.Idle -> IdleInstall(row, onInstall)
    is CatalogInstallState.Running -> RunningInstall(install.lines)
    is CatalogInstallState.Failed -> FailedInstall(row.entry, install, onInstall)
    is CatalogInstallState.Refused -> RefusedInstall(row.entry, install.message, onInstall)
  }
}

/**
 * Install appears only for a probe that answered the entry is missing or unusable: `NotInstalled`
 * is the ordinary offer, `Incompatible` the repair (the script pins the version the consumer
 * accepts). `Installed` offers nothing, `Probing`/`Failed` offer nothing honest yet, and an
 * entry the image already ships has no script to run at all.
 */
@Composable
private fun IdleInstall(row: CatalogRowState, onInstall: (CatalogEntry) -> Unit) {
  val presence = (row.probe as? CatalogProbeState.Answered)?.presence
  if (!row.entry.installable || presence == null || presence is CatalogPresence.Installed) return
  InstallButton(row.entry, onInstall)
}

@Composable
private fun RunningInstall(lines: List<String>) {
  Column(Modifier.padding(top = Spacing.xs)) {
    LinearProgressIndicator(Modifier.fillMaxWidth())
    if (lines.isEmpty()) return@Column
    val tail = lines.takeLast(INSTALL_TAIL_LINES)
    if (lines.size > tail.size) {
      Text("… ${lines.size - tail.size} earlier lines", style = MaterialTheme.typography.bodySmall)
    }
    SelectionContainer { Text(tail.joinToString("\n"), style = codeTextStyle()) }
  }
}

@Composable
private fun FailedInstall(entry: CatalogEntry, failure: CatalogInstallState.Failed, onInstall: (CatalogEntry) -> Unit) {
  Column(Modifier.padding(top = Spacing.xs)) {
    Text(
      "Install failed (exit ${failure.exitCode})",
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.error,
    )
    FailureExcerpt(failure.excerpt)
    InstallButton(entry, onInstall)
  }
}

/** The script's own words about how it failed - absent when it printed nothing. */
@Composable
private fun FailureExcerpt(excerpt: String) {
  if (excerpt.isEmpty()) return
  SelectionContainer { Text(excerpt, style = codeTextStyle()) }
}

@Composable
private fun RefusedInstall(entry: CatalogEntry, message: String, onInstall: (CatalogEntry) -> Unit) {
  Column(Modifier.padding(top = Spacing.xs)) {
    Text(message, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
    InstallButton(entry, onInstall)
  }
}

@Composable
private fun InstallButton(entry: CatalogEntry, onInstall: (CatalogEntry) -> Unit) {
  FocusRingTextButton(
    onClick = { onInstall(entry) },
    modifier = Modifier.semantics { contentDescription = installLabel(entry.name) },
  ) {
    Text("Install")
  }
}

/**
 * How many of a running install's newest lines stay on screen: enough tail to read an error in,
 * few enough that the newest line is still inside the dialog's fold - the dialog scrolls by hand,
 * so showing every line would leave the live end below it.
 */
private const val INSTALL_TAIL_LINES = 10
