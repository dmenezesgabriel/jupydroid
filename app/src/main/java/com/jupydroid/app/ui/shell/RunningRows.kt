package com.jupydroid.app.ui.shell

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jupydroid.app.domain.port.KernelSessionModel
import com.jupydroid.app.theme.Spacing
import com.jupydroid.extension.api.FocusRingIconButton
import com.jupydroid.extension.api.FocusRingTextButton
import com.jupydroid.extension.api.MarginedAlertDialog
import com.jupydroid.extension.api.glyphBesideText

/**
 * One `Section` - the accordion header, then while open its toolbar (the bulk action, disabled on
 * an empty section the way `jp-mod-disabled` dims it, after any [leadingAction]) and its rows.
 */
@Composable
internal fun RunningSection(
  reading: RunningSectionReading,
  onToggle: () -> Unit,
  onBulk: () -> Unit,
  leadingAction: @Composable () -> Unit = {},
  rows: @Composable () -> Unit,
) {
  val title = reading.title
  val collapsed = reading.collapsed
  val bulkLabel = reading.bulkLabel
  val bulkEnabled = reading.bulkEnabled
  val density = LocalDensity.current
  val caret = density.glyphBesideText(SECTION_CARET, MaterialTheme.typography.titleSmall.fontSize)
  val caretIcon = Icons.AutoMirrored.Filled.KeyboardArrowRight.takeIf { title in collapsed }
    ?: Icons.Filled.KeyboardArrowDown
  Column(modifier = Modifier.fillMaxWidth()) {
    Row(
      verticalAlignment = Alignment.CenterVertically,
      // The header reserves Material's minimum itself. A 40dp bare `clickable` borrows the other 8dp from its
      // neighbours at press time and took the top 4dp of the toolbar row's button (ADR-0048,
      // `RunningSidePanelTest.aPressInTheStripReservedAboveShutDownAllReachesTheButton`).
      modifier = Modifier
        .fillMaxWidth()
        .clickable(onClick = onToggle)
        .heightIn(min = LocalMinimumInteractiveComponentSize.current)
        .padding(Spacing.sm),
    ) {
      Icon(
        imageVector = caretIcon,
        contentDescription = null,
        modifier = Modifier.size(caret).testTag(SECTION_CARET_TAG),
      )
      Text(
        text = title,
        style = MaterialTheme.typography.titleSmall,
        modifier = Modifier.padding(start = Spacing.xs),
      )
    }
    if (title !in collapsed) {
      SectionToolbar(bulkLabel, title, bulkEnabled, onBulk, leadingAction)
      rows()
    }
  }
}

/** The section's toolbar while it is open: the bulk action, after any leading control. */
@Composable
private fun SectionToolbar(
  bulkLabel: String,
  title: String,
  bulkEnabled: Boolean,
  onBulk: () -> Unit,
  leadingAction: @Composable () -> Unit,
) {
  Row(modifier = Modifier.fillMaxWidth()) {
    Spacer(modifier = Modifier.weight(1f))
    leadingAction()
    SectionActionButton(bulkLabel, title, enabled = bulkEnabled, onClick = onBulk)
  }
}

/** A section toolbar's button, named with its section so "Close All" in two sections stays two acts. */
@Composable
internal fun SectionActionButton(label: String, section: String, enabled: Boolean, onClick: () -> Unit) {
  FocusRingTextButton(
    onClick = onClick,
    enabled = enabled,
    modifier = Modifier.semantics { contentDescription = "$label: $section" },
  ) {
    Text(label)
  }
}

/**
 * One `Item` - the kind's icon, its label (and the `(kernelId)` detail a session row carries), a
 * tap that opens it, and the trailing `closeIcon` that ends it without asking
 * (`running/src/index.tsx`'s `Item.shutdown` - direct, never confirmed).
 */
@Composable
internal fun RunningRow(reading: RunningRowReading, onOpen: () -> Unit, onShutdown: () -> Unit) {
  val icon = reading.icon
  val label = reading.label
  val detail = reading.detail
  val openDescription = reading.openDescription
  val shutdownDescription = reading.shutdownDescription
  val density = LocalDensity.current
  val glyph = density.glyphBesideText(ROW_ICON, MaterialTheme.typography.bodyMedium.fontSize)
  Row(
    verticalAlignment = Alignment.CenterVertically,
    // A clickable row names its act, not just its label - "running-panel-kernel.ipynb" alone is also the
    // tab's text and the browser's, so the section-qualified name is what a screen reader (and a
    // flow) can address without ambiguity.
    modifier = Modifier
      .fillMaxWidth()
      .semantics { contentDescription = openDescription }
      .clickable(onClick = onOpen)
      .padding(Spacing.sm),
  ) {
    Icon(
      imageVector = icon,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.size(glyph).testTag(ROW_ICON_TAG),
    )
    // The weighted wrapper is what keeps the close button at one x: an unweighted label is measured first
    // with all the width left, so a long name would push the button past the edge. The detail is measured
    // before the label, so it keeps its width and the label is the part that is cut
    // (RunningSidePanelFontScaleTest).
    Row(modifier = Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
      Text(
        text = label,
        style = MaterialTheme.typography.bodyMedium,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = Modifier.weight(1f, fill = false).padding(start = Spacing.sm),
      )
      RunningRowDetail(detail)
    }
    FocusRingIconButton(
      onClick = onShutdown,
      modifier = Modifier.semantics { contentDescription = shutdownDescription },
    ) {
      Icon(
        imageVector = Icons.Filled.Close,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
      )
    }
  }
}

/** The `(kernelId)` detail a session row carries beside its name - absent on a row that has none. */
@Composable
private fun RunningRowDetail(detail: String?) {
  if (detail == null) return
  Text(
    text = detail,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    maxLines = 1,
    modifier = Modifier.padding(start = Spacing.xs),
  )
}

/**
 * The section toolbar's confirm - `showDialog({title: '<label>?', buttons: [Cancel, warn]})`
 * (`running/src/index.tsx:591-612`). The warn button keeps the section's own label, so the answer
 * reads exactly like the control that asked.
 */
@Composable
internal fun BulkConfirmationDialog(pending: PendingBulk, onConfirm: () -> Unit, onDismiss: () -> Unit) {
  MarginedAlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(pending.title) },
    text = { Text(pending.body) },
    confirmButton = {
      FocusRingTextButton(
        onClick = onConfirm,
        modifier = Modifier.semantics { contentDescription = "Confirm ${pending.confirmLabel}" },
      ) {
        Text(pending.confirmLabel, color = MaterialTheme.colorScheme.error)
      }
    },
    dismissButton = { FocusRingTextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}

/** `trans._n` over the row count - the reference counts its kernels; this section counts sessions. */
internal fun kernelShutdownAllText(count: Int): String {
  val sessions = "the running kernel session".takeIf { count == 1 } ?: "$count running kernel sessions"
  return "Are you sure you want to permanently shut down $sessions?"
}

/**
 * `consoleIcon`/`notebookIcon`/`jupyterIcon` by session type, in the app's own glyph set.
 *
 * A table rather than a `when` because `Session.IModel.type` is a `String`: no compiler can prove
 * the kinds exhaustive, and a kind the model does not define is drawn as the file it is.
 */
internal fun sessionIcon(session: KernelSessionModel): ImageVector = SESSION_ICONS[session.type] ?: FILE_SESSION_ICON

/** One row per document kind `Session.IModel.type` names. */
private val SESSION_ICONS: Map<String, ImageVector> = mapOf(
  "notebook" to Icons.AutoMirrored.Filled.MenuBook,
  "console" to Icons.Filled.Code,
  "file" to Icons.AutoMirrored.Filled.InsertDriveFile,
)

private val FILE_SESSION_ICON = Icons.AutoMirrored.Filled.InsertDriveFile

/** The fold a header tap flips - [title] is the section's own name, so the set is the fold. */
internal fun List<String>.toggled(title: String): List<String> =
  (this - title).takeIf { title in this } ?: (this + title)

/** A bulk ask waiting on its confirm - the dialog's three strings and the act it gates. */
internal class PendingBulk(val title: String, val body: String, val confirmLabel: String, val run: () -> Unit)

/** `lm-AccordionPanel-titleCollapser`'s own slot - `height: 16px` (`ui-components/style/sidepanel.css:93`). */
private val SECTION_CARET = 16.dp

/** `jp-RunningSessions-icon`'s own slot - `width: 16px; height: 16px` (`running/style/base.css:86-89`). */
private val ROW_ICON = 16.dp

internal const val SECTION_CARET_TAG = "Running section caret"
internal const val ROW_ICON_TAG = "Running row icon"
