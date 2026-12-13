package com.jupydroid.app.ui.explorer

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import com.jupydroid.app.domain.model.WorkspaceEntry
import com.jupydroid.app.domain.model.WorkspaceEntryKind
import com.jupydroid.app.theme.Spacing
import com.jupydroid.app.theme.chromePalette
import com.jupydroid.app.ui.relativeTime
import com.jupydroid.extension.api.FocusRingDropdownMenuItem
import com.jupydroid.extension.api.glyphBesideText
import java.time.Instant

/**
 * How much of the row's foreground its time is drawn with: vscode's `.label-description` is the
 * label at `opacity: .7`, not a colour of its own (`iconlabel.css:66-69` at `3f3380c668d`).
 */
private const val DESCRIPTION_ALPHA = 0.7f

/**
 * One entry: an icon that says what it is, and its name.
 *
 * The icon carries the kind for a scanning eye and its `contentDescription` carries it for a
 * screen reader, which is the same split the reference makes between its file-type icons and the
 * `data-isdir` its own menu selectors read.
 */
@Composable
internal fun EntryRow(
  entry: WorkspaceEntry,
  now: Instant,
  isOpen: Boolean,
  onOpen: () -> Unit,
  onRename: () -> Unit,
  onDelete: () -> Unit,
) {
  val directory = entry.kind == WorkspaceEntryKind.DIRECTORY
  val glyph = LocalDensity.current.glyphBesideText(LISTING_ROW_ICON, MaterialTheme.typography.bodyLarge.fontSize)
  // Stated, not inherited: this screen's `Scaffold` derives its content colour from
  // `sideBarBackground` by hex, which lands on `surfaceVariant` and so on the secondary text colour
  // (`ExplorerRowColourTest`).
  val rowForeground = when (isOpen) {
    true -> chromePalette.listInactiveSelectionForeground
    false -> chromePalette.sideBarForeground
  }
  var menuOpen by remember { mutableStateOf(false) }
  val dismiss: () -> Unit = { menuOpen = false }
  val rename: () -> Unit = {
    menuOpen = false
    onRename()
  }
  val delete: () -> Unit = {
    menuOpen = false
    onDelete()
  }
  // The same items the long press opens, in the local context menu TalkBack reads. A long press is
  // not reachable by a screen reader at all, which the cell actions already paid to learn.
  val actions = remember(entry.path, onRename, onDelete) {
    listOf(
      CustomAccessibilityAction("Rename") {
        onRename()
        true
      },
      CustomAccessibilityAction("Delete") {
        onDelete()
        true
      },
    )
  }
  Row(
    modifier = Modifier
      .fillMaxWidth()
      // One accessible item rather than an icon and two Texts, so a row reads as
      // "Nested.ipynb, just now, selected" instead of making TalkBack walk three nodes - and so
      // `selected` is found on the node the name is on.
      .semantics(mergeDescendants = true) {
        selected = isOpen
        customActions = actions
      }
      // `list.inactiveSelectionBackground`, stated by the side bar this row is drawn in rather
      // than borrowed from `secondaryContainer` - which also served the search toggles and two
      // contextual bars, and could not stay opaque for them and translucent here.
      .background(
        when (isOpen) {
          true -> chromePalette.listInactiveSelectionBackground
          false -> Color.Transparent
        },
      )
      // Long press for the row's own actions, which is the touch equivalent of the reference's
      // right-click context menu (`filebrowser-extension`) and of Winlator's per-row menu - and is
      // already what a notebook row on Home opens.
      .combinedClickable(onClick = onOpen, onLongClick = { menuOpen = true })
      .padding(horizontal = Spacing.lg, vertical = Spacing.lg),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      // The reference gives every row a file-type icon from its icon registry; these are the
      // Material equivalents. AutoMirrored because the page-corner fold flips in a right-to-left
      // locale, the same way the breadcrumb's chevron does.
      imageVector = when (directory) {
        true -> Icons.Filled.Folder
        false -> Icons.AutoMirrored.Filled.InsertDriveFile
      },
      contentDescription = "Folder".takeIf { directory } ?: "File",
      tint = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.size(glyph).testTag(ENTRY_ROW_ICON_TAG),
    )
    // The name and its time stack rather than sitting in two columns: `DirListing` gives
    // `last_modified` a column of its own, and a 320dp phone has no second column to give it -
    // the reference itself narrows the format as the space shrinks (`listing.ts:1061-1073`), and
    // this is the end of that scale.
    Column(modifier = Modifier.padding(start = Spacing.lg)) {
      Text(
        text = entry.name,
        style = MaterialTheme.typography.bodyLarge,
        color = rowForeground,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
      )
      Text(
        text = relativeTime(entry.updatedAt, now),
        style = MaterialTheme.typography.bodySmall,
        color = rowForeground.copy(alpha = DESCRIPTION_ALPHA),
      )
    }
    EntryActionsMenu(menuOpen, dismiss, rename, delete)
  }
}

/** The row's own menu, the touch equivalent of the reference's right-click context menu. */
@Composable
internal fun EntryActionsMenu(expanded: Boolean, onDismiss: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit) {
  DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
    FocusRingDropdownMenuItem(text = { Text("Rename") }, onClick = onRename)
    FocusRingDropdownMenuItem(text = { Text("Delete") }, onClick = onDelete)
  }
}
