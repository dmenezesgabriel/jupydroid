package com.jupydroid.extensions.ai.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.dp
import com.jupydroid.extension.api.DeleteFileDialog
import com.jupydroid.extension.api.RenameFileDialog
import com.jupydroid.extension.api.focusRing
import com.jupydroid.extension.api.glyphBesideText
import com.jupydroid.extensions.ai.domain.ChatFile
import com.jupydroid.extensions.ai.domain.ChatFiles
import com.jupydroid.extensions.ai.domain.ChatFilesException
import com.jupydroid.extensions.ai.domain.McpSettingsFile
import com.jupydroid.extensions.ai.domain.QueuedQuestionsStore
import com.jupydroid.extensions.ai.domain.QueuedQuestionsStoreException
import com.jupydroid.extensions.ai.domain.byName
import kotlinx.coroutines.launch

/** Where reading the workspace's chats stands. */
private sealed interface ChatListing {
  data object Pending : ChatListing

  /** [notice] is what an act on the list could not do, said above the chats rather than instead of them. */
  data class Listed(val chats: List<ChatFile>, val notice: String? = null) : ChatListing

  data class Failed(val message: String) : ChatListing
}

/**
 * What the panel shows with no chat open: every chat by name, after jupyter-chat's own words
 * (jupyter-chat@2c224bc `packages/jupyter-chat/src/widgets/placeholder.tsx`), or its "No chat opened"
 * when there is none, under jupyter-chat's New chat, which makes an untitled chat and opens it.
 *
 * jupyter-chat draws each name as a bare link-styled button (`style/placeholder.css`); here each is a
 * row, as VS Code draws its sessions (vscode@3f3380c
 * `src/vs/workbench/contrib/chat/browser/agentSessions/agentSessionsViewer.ts`), since a touchscreen
 * has no hover to say that a line of text can be pressed.
 *
 * A long press on a chat offers Rename, in the host's own [RenameFileDialog], and Delete, after the
 * host's own [DeleteFileDialog], as a long press on a row of the explorer does for the same files.
 * No chat is open while the list is shown, so none holds a socket on the file Delete removes
 * ([ChatFiles.delete]). The questions a chat has waiting in [queues] go with it: a rename moves them
 * to its new path, and a delete forgets them, so a later chat given its old name asks none of them.
 *
 * **Read when the list is shown**: opening a chat and coming back reads the workspace again, so a
 * chat made or removed elsewhere meanwhile is listed as it now stands. A rename or a delete reads it
 * again too.
 *
 * Beside New chat, MCP servers opens [McpSettingsFile] through [onOpenMcpSettings]: the servers are
 * the workspace's, handed to the agent of every chat, so they are reached from the list rather than
 * from one chat.
 */
@Composable
internal fun ChatList(
  files: ChatFiles,
  queues: QueuedQuestionsStore,
  onOpen: (ChatFile) -> Unit,
  onOpenMcpSettings: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val listingState = remember(files) { mutableStateOf<ChatListing>(ChatListing.Pending) }
  var listing by listingState
  val readsState = remember(files) { mutableIntStateOf(0) }
  val reads by readsState
  var renaming by remember(files) { mutableStateOf<ChatFile?>(null) }
  var deleting by remember(files) { mutableStateOf<ChatFile?>(null) }
  LaunchedEffect(files, reads) {
    listing = try {
      ChatListing.Listed(files.list().byName())
    } catch (failure: ChatFilesException) {
      ChatListing.Failed(failure.message.orEmpty())
    }
  }
  val scope = rememberCoroutineScope()
  // What an act on a chat could not do is said above the list, so every chat is still there to open.
  val actThenRead: (suspend () -> Unit) -> Unit = { act ->
    scope.launch { actOrNotice(act, readsState, listingState) }
  }
  val onNew: () -> Unit = {
    scope.launch { createAndOpen(files, onOpen, listingState) }
  }
  // Rename and Delete, as a long press on a row of the explorer offers them for the same files.
  val actionsFor: (ChatFile) -> List<ChatRowAction> = { chat ->
    listOf(ChatRowAction("Rename") { renaming = chat }, ChatRowAction("Delete") { deleting = chat })
  }
  // A rename moves the questions waiting in the chat to its new path; a delete forgets them.
  val moveAlong: (ChatFile, String) -> Unit = { chat, name ->
    actThenRead { queues.move(chat, to = files.rename(chat, name)) }
  }
  val forgetAlong: (ChatFile) -> Unit = { chat ->
    actThenRead {
      files.delete(chat)
      queues.write(chat, emptyList())
    }
  }
  Column(modifier = modifier.fillMaxSize().testTag("chat-list")) {
    when (val shown = listing) {
      ChatListing.Pending -> Unit
      is ChatListing.Failed -> Text(shown.message, color = MaterialTheme.colorScheme.error)
      is ChatListing.Listed if shown.chats.isEmpty() -> {
        Text("No chat opened", style = MaterialTheme.typography.titleMedium)
        ChatListActions(onNew, onOpenMcpSettings)
      }
      is ChatListing.Listed -> {
        ChatListActions(onNew, onOpenMcpSettings)
        ListingNotice(shown.notice)
        ChatRows(shown.chats, onOpen, actionsFor)
      }
    }
  }
  renaming?.let { chat ->
    RenameFileDialog(
      currentTitle = chat.name,
      onConfirm = { name ->
        renaming = null
        moveAlong(chat, name)
      },
      onDismiss = { renaming = null },
      heading = "Rename chat",
      // The whole name, since `.chat` is not shown for the selection to stop short of.
      initialSelection = { TextRange(0, it.length) },
    )
  }
  deleting?.let { chat ->
    DeleteFileDialog(
      chat.name,
      onDelete = {
        deleting = null
        forgetAlong(chat)
      },
      onDismiss = { deleting = null },
    )
  }
}

/** This listing with [notice] said above its chats, or [notice] instead when none were listed. */
private fun ChatListing.withNotice(notice: String): ChatListing =
  (this as? ChatListing.Listed)?.copy(notice = notice) ?: ChatListing.Failed(notice)

/** What an act on a chat could not do, said above the list so every chat is still there to open. */
@Composable
private fun ListingNotice(notice: String?) {
  notice?.let { Text(it, color = MaterialTheme.colorScheme.error) }
}

/** Runs [act], reads the list again, and says above it what the act could not do. */
private suspend fun actOrNotice(act: suspend () -> Unit, reads: MutableState<Int>, listing: MutableState<ChatListing>) {
  try {
    act()
    reads.value++
  } catch (failure: ChatFilesException) {
    val current = listing.value
    listing.value = current.withNotice(failure.message.orEmpty())
  } catch (failure: QueuedQuestionsStoreException) {
    val current = listing.value
    listing.value = current.withNotice(failure.message.orEmpty())
  }
}

/** New chat: the one [files] makes, opened at once; a failure to make it is the list's own failure. */
private suspend fun createAndOpen(files: ChatFiles, onOpen: (ChatFile) -> Unit, listing: MutableState<ChatListing>) {
  try {
    onOpen(files.create())
  } catch (failure: ChatFilesException) {
    listing.value = ChatListing.Failed(failure.message.orEmpty())
  }
}

/** One of a chat row's actions: an item of its long-press menu, and a custom action of its own. */
internal class ChatRowAction(val label: String, val run: () -> Unit)

/**
 * What the list offers above its chats: a new chat, and the MCP servers every chat's agent gets.
 *
 * The buttons share a line while they fit and the second drops under the first when they do not. In
 * a `Row` the first kept its full width and the second got the remainder, so at twice the font scale
 * on a 320 dp phone "MCP servers" was drawn a letter or two to a line
 * (`ChatListFontScaleTest.mcpServersKeepsItsWholeWordsOnAPhoneAtTwiceTheFontScale`).
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChatListActions(onNew: () -> Unit, onOpenMcpSettings: () -> Unit) {
  FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
    // jupyter-chat's New chat, its `addIcon` before the label (jupyter-chat@2c224bc `placeholder.tsx`).
    ChatListButton("New chat", Icons.Filled.Add, onNew)
    // VS Code's MCP entries carry `Codicon.server` (vscode@3f3380c
    // `src/vs/workbench/contrib/mcp/browser/mcpCommands.ts`); `Dns` is Material's server rack.
    ChatListButton("MCP servers", Icons.Outlined.Dns, onOpenMcpSettings)
  }
}

@Composable
private fun ChatListButton(label: String, icon: ImageVector, onClick: () -> Unit) {
  val labelSize = MaterialTheme.typography.labelLarge.fontSize
  val glyph = LocalDensity.current.glyphBesideText(ButtonDefaults.IconSize, labelSize)
  OutlinedButton(
    onClick = onClick,
    modifier = Modifier.padding(vertical = 8.dp).focusRing().testTag("chat-list-button-$label"),
  ) {
    Icon(
      icon,
      contentDescription = null,
      modifier = Modifier.size(glyph).testTag("chat-list-glyph-$label"),
    )
    Text(label, modifier = Modifier.padding(start = ButtonDefaults.IconSpacing))
  }
}
