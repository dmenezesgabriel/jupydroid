package com.jupydroid.extensions.ai.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.jupydroid.extension.api.FocusRingDropdownMenuItem
import com.jupydroid.extension.api.glyphBesideText
import com.jupydroid.extensions.ai.domain.ChatFile

/** The chats in one bordered box, a line between each and the next, as the question's box is drawn. */
@Composable
internal fun ChatRows(
  chats: List<ChatFile>,
  onOpen: (ChatFile) -> Unit,
  actionsFor: (ChatFile) -> List<ChatRowAction>,
) {
  Text(
    "Open an existing chat:",
    style = MaterialTheme.typography.labelLarge,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(bottom = 8.dp),
  )
  val shape = RoundedCornerShape(8.dp)
  LazyColumn(modifier = Modifier.fillMaxWidth().border(1.dp, MaterialTheme.colorScheme.outline, shape).clip(shape)) {
    itemsIndexed(chats, key = { _, chat -> chat.path }) { index, chat ->
      SeparatedChatRow(index, chat, onOpen, actionsFor)
    }
  }
}

/** One chat's row, with the line that separates it from the one above when it is not the first. */
@Composable
private fun SeparatedChatRow(
  index: Int,
  chat: ChatFile,
  onOpen: (ChatFile) -> Unit,
  actionsFor: (ChatFile) -> List<ChatRowAction>,
) {
  if (index > 0) {
    HorizontalDivider(
      color = MaterialTheme.colorScheme.outlineVariant,
      modifier = Modifier.testTag("chat-row-divider"),
    )
  }
  ChatRow(chat, onOpen = { onOpen(chat) }, actions = actionsFor(chat))
}

/** The size of a Material list item's leading icon, from which the icon grows with the name beside it. */
private val CHAT_ROW_ICON = 24.dp

/**
 * A Material one-line list item: 56 dp, the whole width pressable, an icon before the name.
 *
 * A long press opens its actions, as a row of the explorer does
 * (`app/src/main/java/com/jupydroid/app/ui/explorer/ExplorerScreen.kt`, `EntryRow`), and the same
 * actions are the row's custom actions, since a screen reader cannot long-press.
 */
@Composable
private fun ChatRow(chat: ChatFile, onOpen: () -> Unit, actions: List<ChatRowAction>) {
  val density = LocalDensity.current
  val glyph = density.glyphBesideText(CHAT_ROW_ICON, MaterialTheme.typography.bodyLarge.fontSize)
  var menuOpen by remember { mutableStateOf(false) }
  val spoken = actions.map { action ->
    CustomAccessibilityAction(action.label) {
      action.run()
      true
    }
  }
  Row(
    modifier = Modifier
      .fillMaxWidth()
      .heightIn(min = 56.dp)
      .semantics(mergeDescendants = true) { customActions = spoken }
      .combinedClickable(onClick = onOpen, onLongClick = { menuOpen = true })
      .padding(horizontal = 16.dp)
      .testTag("chat-row"),
    verticalAlignment = Alignment.CenterVertically,
  ) {
    Icon(
      Icons.AutoMirrored.Outlined.Chat,
      contentDescription = null,
      tint = MaterialTheme.colorScheme.onSurfaceVariant,
      modifier = Modifier.size(glyph).testTag("chat-row-glyph"),
    )
    Text(
      chat.name,
      style = MaterialTheme.typography.bodyLarge,
      maxLines = 1,
      overflow = TextOverflow.Ellipsis,
      modifier = Modifier.padding(start = 16.dp),
    )
    ActionsMenu(actions, expanded = menuOpen, onDismiss = { menuOpen = false })
  }
}

/** The row's actions in its long-press menu, [expanded] while it is open. */
@Composable
private fun ActionsMenu(actions: List<ChatRowAction>, expanded: Boolean, onDismiss: () -> Unit) {
  DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
    actions.forEach { action -> ActionItem(action, onDismiss) }
  }
}

/** One action of a chat's menu: its label, and the action it runs once the menu is closed. */
@Composable
private fun ActionItem(action: ChatRowAction, onDismiss: () -> Unit) {
  FocusRingDropdownMenuItem(
    text = { Text(action.label) },
    onClick = {
      onDismiss()
      action.run()
    },
  )
}
