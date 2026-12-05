package com.jupydroid.app.ui.launcher

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.jupydroid.app.theme.Spacing
import com.jupydroid.app.theme.editorPalette
import com.jupydroid.extension.api.FocusRingTextButton
import com.jupydroid.extension.api.MarginedAlertDialog

/** `jp-Launcher-content`'s `width: 85%` - the centred column the cards and sections live in. */
private const val CONTENT_WIDTH = 0.85f

/** `jp-Launcher-sectionHeader`'s `margin-left: 5px` - tuned to align the title with the cards. */
private val SECTION_TITLE_INDENT = 5.dp

/**
 * The Launcher - `packages/launcher/src/widget.tsx`. A sectioned grid of cards over the document
 * surface; every geometry is the reference CSS's own: 7.692em card, 8px margin, 1px
 * `border-color2`, `layout-color0` fill, 5.231em icon area over a 2.462em label
 * (`base.css:6-15,60-177`). Kernel cards draw the reference's `noKernelIcon` fallback - the
 * label's first letter at 4em in the section's icon colour - which is what a kernelspec with no
 * icon_url is supposed to look like, and the user asked for the letter tile.
 */
@Composable
fun LauncherScreen(
  cwd: String,
  viewModel: LauncherViewModel,
  onLaunched: (LaunchedDocument) -> Unit,
  modifier: Modifier = Modifier,
) {
  val error by viewModel.error.collectAsStateWithLifecycle()
  val items by viewModel.items.collectAsStateWithLifecycle()
  // What a card's tap runs: its command at this screen's own directory, answering the caller's
  // `onLaunched` - the reference's `commands.execute(item.command, {cwd: launcher.cwd})`.
  val onLaunch: (LauncherItem) -> Unit = { item -> viewModel.launch(item, cwd, onLaunched) }
  Scaffold(
    // `testTagsAsResourceId` is what the cards' LAUNCHER_CARD_TAGs ride to a Maestro flow - the
    // same line TerminalPaneScreen sets for `console-input-field`'s own reachability.
    modifier = modifier.fillMaxSize().semantics { testTagsAsResourceId = true }.testTag("launcher-screen"),
    containerColor = editorPalette.editorBackground,
    // No top bar at all: the tab above names it (`title.label` is the strip's, not a panel
    // row's) and leaving it is the strip's own act - ✕ where the launcher is closable
    // (`main.title.closable`, `launcher-extension/src/index.ts:126`), the arrow below two panes.
    // The strip already consumed the status-bar insets, so the content needs no spacer either.
  ) { padding ->
    Column(
      modifier = Modifier
        .padding(padding)
        .fillMaxSize()
        .verticalScroll(rememberScrollState()),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      LauncherSections(cwd, items, onLaunch)
    }
  }
  error?.let { message -> LauncherErrorDialog(message, viewModel::dismissError) }
}

/** `showErrorMessage('Error', error)` - the reference reports a failed command in a dialog. */
@Composable
private fun LauncherErrorDialog(message: String, onDismiss: () -> Unit) {
  MarginedAlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Error") },
    text = { Text(message) },
    confirmButton = { FocusRingTextButton(onClick = onDismiss) { Text("OK") } },
  )
}

/** `jp-Launcher-content`: width 85%, padding-top 1.231em, sides 2.462em - the centred column of sections. */
@Composable
private fun LauncherSections(cwd: String, items: List<LauncherItem>, onLaunch: (LauncherItem) -> Unit) {
  Column(
    modifier = Modifier.fillMaxWidth(CONTENT_WIDTH).padding(top = Spacing.lg),
  ) {
    CwdHeading(cwd)
    LauncherCategory.entries.forEach { category -> LauncherSection(category, items, onLaunch) }
  }
}

/**
 * `jp-Launcher-cwd h3` - font-size2, ui-font-color1, margin 1em 0. The reference draws the path
 * verbatim, so at the root this is an empty heading - no stray "/".
 *
 * An empty `h3` has no line box, so its two 1em margins collapse into one
 * (`jupyterlab@7f0e690680a7 packages/launcher/style/base.css:43-48`): at the root the heading is one
 * [Spacing.lg] of space, not a 20dp line between two of them
 * (`LauncherScreenTest.anEmptyCwdHeadingLeavesOneMarginRatherThanALineBetweenTwo`).
 */
@Composable
private fun CwdHeading(cwd: String) {
  if (cwd.isEmpty()) {
    Spacer(Modifier.height(Spacing.lg))
    return
  }
  Text(
    text = cwd,
    style = MaterialTheme.typography.titleSmall,
    color = MaterialTheme.colorScheme.onSurface,
    modifier = Modifier.padding(vertical = Spacing.lg),
  )
}

/** A `jp-Launcher-section`: title row with the `border-color2` rule under it, then the cards. */
@Composable
private fun LauncherSection(category: LauncherCategory, items: List<LauncherItem>, onLaunch: (LauncherItem) -> Unit) {
  val shown = items.filter { it.category == category }
  if (shown.isEmpty()) return
  Column(Modifier.padding(bottom = Spacing.md)) {
    // `jp-Launcher-sectionHeader`: margin-left 5px, border-bottom border-color2, margin-bottom 8px.
    Row(
      modifier = Modifier.padding(start = SECTION_TITLE_INDENT, bottom = Spacing.sm),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      Text(
        text = category.label,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.onSurface,
      )
      HorizontalDivider(
        modifier = Modifier.padding(start = Spacing.md).weight(1f),
        color = MaterialTheme.colorScheme.outlineVariant,
      )
    }
    LauncherCardFlow(shown, onLaunch)
  }
}
