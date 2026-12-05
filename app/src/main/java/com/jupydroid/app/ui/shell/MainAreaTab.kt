package com.jupydroid.app.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation3.runtime.NavKey
import com.jupydroid.app.Console
import com.jupydroid.app.ContributedDocument
import com.jupydroid.app.Editor
import com.jupydroid.app.FileEditor
import com.jupydroid.app.Launcher
import com.jupydroid.app.Licences
import com.jupydroid.app.OpenDocument
import com.jupydroid.app.Settings
import com.jupydroid.app.Terminal
import com.jupydroid.app.theme.Spacing
import com.jupydroid.app.theme.chromePalette
import com.jupydroid.app.ui.DirtyMarker
import com.jupydroid.extension.api.DocumentContribution
import com.jupydroid.extension.api.FocusRingDropdownMenuItem
import com.jupydroid.extension.api.glyphBesideText

/**
 * One `lm-TabBar-tab`: the kind's icon, the `title.label`, and the close icon that swaps for the
 * `jp-mod-dirty` busy dot while the document owes a write (`ui-components/style/icons.css:268-278`).
 * The dot stays the close *button* - the reference hides the swap behind `:hover`, and a touch
 * screen has none, so here the dot itself is what a dirty tab's close is tapped on.
 *
 * A long press is the tab's context menu - the press is the only gesture left once click
 * activates. Every tab's menu leads with `application:close-other-tabs` and
 * `application:close-right-tabs`, bound to every main-area tab at ranks 4 and 5 (jupyterlab@7f0e690
 * `packages/application-extension/schema/commands.json` `context`) - the close group VS Code's
 * `EditorTitleContext` and IntelliJ's `EditorTabPopupMenu` lead with too (ADR-0103). Beneath them, a document
 * tab holds `docmanager:rename`, the `document-title`-bound command,
 * Save As, which VS Code keeps on the same menu (vscode@3f3380c
 * `src/vs/workbench/contrib/files/browser/fileActions.contribution.ts`, `SAVE_FILE_AS_COMMAND_ID`),
 * `docmanager:restore-checkpoint`, which the reference keeps in the File menu beside them, and
 * `docmanager:duplicate` and `docmanager:delete`, which it binds to the tab with rename. A tab an
 * extension draws may move to its side panel instead, jupyter-chat's "Move the chat to the side panel"
 * (jupyter-chat@2c224bc `packages/jupyterlab-chat-extension/src/index.ts`, `moveChat`).
 */
@Composable
internal fun MainAreaTab(
  /** `title.icon` - see [tabIcon]. */
  icon: ImageVector,
  title: String,
  document: OpenDocument?,
  active: Boolean,
  closable: Boolean,
  renameable: Boolean,
  width: Dp,
  /** `closeOtherTabs.isEnabled`: a second tab exists. */
  canCloseOthers: Boolean,
  /** `closeRightTabs.isEnabled`: a tab exists after this one. */
  canCloseRight: Boolean,
  onActivate: () -> Unit,
  onClose: () -> Unit,
  onCloseOthers: () -> Unit,
  onCloseRight: () -> Unit,
  onRename: () -> Unit,
  onSaveAs: () -> Unit,
  onRevert: () -> Unit,
  onDuplicate: () -> Unit,
  onDelete: () -> Unit,
  /** `moveChat` from the main area, or null for a tab whose contribution gives no side panel to move to. */
  onMoveToSidePanel: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
) {
  val chrome = chromePalette
  val glyph = LocalDensity.current.glyphBesideText(TAB_ICON)
  var menuOpen by remember { mutableStateOf(false) }
  val dirty by document?.dirty?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(false) }
  // Named at this level rather than written inside the menu's own content block, where every row's
  // callback sat three levels down (`principle-flat-methods`).
  val menuRows: @Composable ColumnScope.() -> Unit = menu@{
    FocusRingDropdownMenuItem(
      text = { Text("Close All Other Tabs") },
      enabled = canCloseOthers,
      onClick = {
        menuOpen = false
        onCloseOthers()
      },
    )
    FocusRingDropdownMenuItem(
      text = { Text("Close Tabs to Right") },
      enabled = canCloseRight,
      onClick = {
        menuOpen = false
        onCloseRight()
      },
    )
    MoveToSidePanelRow(
      move = onMoveToSidePanel,
      onOpen = {
        menuOpen = false
        onMoveToSidePanel?.invoke()
      },
    )
    // `docmanager:*` binds to `[data-type="document-title"]` alone: a tab without a path stops here.
    if (!renameable) return@menu
    HorizontalDivider()
    FocusRingDropdownMenuItem(
      text = { Text("Rename…") },
      onClick = {
        menuOpen = false
        onRename()
      },
    )
    // Greyed for a tab whose document has not registered: nothing is held on screen to copy.
    FocusRingDropdownMenuItem(
      text = { Text("Save As…") },
      enabled = document != null,
      onClick = {
        menuOpen = false
        onSaveAs()
      },
    )
    FocusRingDropdownMenuItem(
      text = { Text("Revert to Checkpoint…") },
      enabled = document != null,
      onClick = {
        menuOpen = false
        onRevert()
      },
    )
    FocusRingDropdownMenuItem(
      text = { Text("Duplicate") },
      enabled = document != null,
      onClick = {
        menuOpen = false
        onDuplicate()
      },
    )
    FocusRingDropdownMenuItem(
      text = { Text("Delete…") },
      enabled = document != null,
      onClick = {
        menuOpen = false
        onDelete()
      },
    )
  }
  Column(modifier = modifier.width(width)) {
    // `jp-mod-current::before` / `tab.activeBorderTop` - the brand line the current tab wears.
    Box(
      modifier = Modifier
        .fillMaxWidth()
        .height(ACTIVE_EDGE)
        .background(
          when (active) {
            true -> chrome.tabActiveBorderTop
            false -> Color.Transparent
          },
        ),
    )
    Row(
      verticalAlignment = Alignment.CenterVertically,
      modifier = Modifier
        .fillMaxWidth()
        .height(TAB_HEIGHT)
        .background(
          when (active) {
            true -> chrome.tabActiveBackground
            false -> chrome.tabInactiveBackground
          },
        )
        .trailingBorder(chrome.tabBorder)
        .semantics {
          contentDescription = "Tab: $title"
          selected = active
        }
        .combinedClickable(
          onClick = onActivate,
          onLongClick = { menuOpen = true },
          onLongClickLabel = "Tab actions",
        )
        .padding(start = Spacing.sm, end = Spacing.xs),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(glyph).testTag(TAB_GLYPH_TAG),
      )
      TabTitle(title)
      TabCloseButton(
        title = title,
        dirty = dirty,
        closable = closable,
        glyph = glyph,
        onClose = onClose,
      )
    }
  }
  DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }, content = menuRows)
}

/**
 * The tab's label. Cleared, not merged: the row already announces itself as "Tab: $title", and a
 * bare text node here is the document's title a second time - which turns every
 * `onNodeWithText(title)` in the navigation tests into a two-node match.
 */
@Composable
private fun RowScope.TabTitle(title: String) {
  Text(
    text = title,
    style = MaterialTheme.typography.bodySmall,
    maxLines = 1,
    overflow = TextOverflow.Ellipsis,
    modifier = Modifier.padding(start = Spacing.xs).weight(1f).clearAndSetSemantics {},
  )
}

/**
 * The close slot, present only on a closable tab.
 *
 * A document that owes a write wears the dot instead of the ✕, and the dot is still the button
 * (`ui-components/style/icons.css:268-278`).
 */
@Composable
private fun TabCloseButton(title: String, dirty: Boolean, closable: Boolean, glyph: Dp, onClose: () -> Unit) {
  if (!closable) return
  Box(
    contentAlignment = Alignment.Center,
    modifier = Modifier
      .size(TAB_CLOSE_TOUCH)
      .semantics { contentDescription = "Close tab: $title" }
      .clickable(onClick = onClose),
  ) {
    if (dirty) return@Box DirtyMarker()
    Icon(
      imageVector = Icons.Filled.Close,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.size(glyph),
    )
  }
}

/** `moveChat` from the main area: present only for a contributed tab that gives one. */
@Composable
private fun MoveToSidePanelRow(move: (() -> Unit)?, onOpen: () -> Unit) {
  if (move == null) return
  HorizontalDivider()
  FocusRingDropdownMenuItem(text = { Text("Move to side panel") }, onClick = onOpen)
}

/**
 * `title.icon` - the kind's own glyph (its `filetype` SVG), in the Material equivalents the app
 * draws. `internal` because the Running panel's Open Tabs row wears the same one - `OpenTab.icon()`
 * returns `widget.title.icon`, the strip's own property (`running-extension/src/opentabs.ts:110-112`).
 * A contributed document wears the glyph its contribution gave, found by the id its key carries.
 */
internal fun tabIcon(key: NavKey, documentContributions: List<DocumentContribution>): ImageVector {
  // Seeded with the file glyph because `NavKey` is navigation3's open interface: the keys the strip
  // does not name - the Spaces home, the browser - and any key a later contribution adds wear it.
  var icon = Icons.AutoMirrored.Filled.InsertDriveFile
  when (key) {
    is Editor -> icon = Icons.AutoMirrored.Filled.MenuBook
    is FileEditor -> icon = Icons.AutoMirrored.Filled.InsertDriveFile
    is Terminal -> icon = Icons.Filled.Terminal
    is Console -> icon = Icons.Filled.Code
    Launcher -> icon = Icons.AutoMirrored.Filled.OpenInNew
    Settings -> icon = Icons.Filled.Settings
    Licences -> icon = Icons.Filled.Description
    is ContributedDocument -> icon = documentContributions.find { it.id == key.contributionId }?.icon ?: icon
  }
  return icon
}

/**
 * The `filetype` glyph's slot - a step under the reference's `jp-icon3` 16px so the ellipsized
 * label keeps the extra room where a tab is squeezed to the 96dp floor.
 */
private val TAB_ICON = 14.dp

/** The leading glyph's node, which has no description to find it by; `MainAreaTabFontScaleTest` reads its size. */
internal const val TAB_GLYPH_TAG = "Tab glyph"

/**
 * A ✕-sized slot - JupyterLab's close icon is ~16px. The slot is all the close reserves; a press reaches
 * further, 40dp across and the row's 32dp down at two panes, because Compose widens a clickable's area to
 * 48dp and a neighbour's direct hit cuts it (ADR-0142, `TabCloseTouchAreaTest`).
 */
private val TAB_CLOSE_TOUCH = 24.dp
