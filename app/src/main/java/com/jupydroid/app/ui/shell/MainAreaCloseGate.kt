package com.jupydroid.app.ui.shell

import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.navigation3.runtime.NavKey
import com.jupydroid.app.OpenDocument
import com.jupydroid.app.OpenDocuments
import com.jupydroid.app.closeMainAreaTab
import com.jupydroid.app.documentIn
import com.jupydroid.app.leaveWorkspace
import com.jupydroid.app.mainAreaTabTitle
import com.jupydroid.app.ui.SaveBeforeCloseDialog

/**
 * `application:close`'s dirty gate, mounted once and shared by every control that empties a
 * main-area slot - the tab strip's ✕, the one-pane Up arrow, and the Running panel's own close
 * (`running:close`, `running-extension/src/index.ts`) - and by every control that leaves the
 * workspace: the one-pane strip's Spaces control and the rail's Spaces row.
 *
 * Hoisted to the caller for the reason `SaveBeforeCloseGate` exists for screens: the dialog must
 * outlive the tab that opened the ask, and when the ask comes from the Running panel the tab's
 * entry may not be on screen at all - so the state lives above [TabbedDocumentPane], not in it.
 *
 * The returned lambda is `saveBeforeClose` word for word (`docmanager/src/dialogs.ts:155`): a
 * dirty document is asked about first and the close is the flush's continuation - a save that
 * cannot be made never runs it, so the document stays (`widgetmanager.ts:353-365`).
 *
 * Several asks can land in one pass - the Running panel's "Close All" is `widgets('main').forEach
 * { it.close() }` (`opentabs.ts:82-86`), which the reference answers with one dialog per dirty
 * widget at once. A phone has one modal surface, so the asks **queue** here instead: the first
 * document's question is answered before the second's is shown, in the order the rows were closed.
 * A repeated ask for a tab already queued is the same ask and does not join the queue again.
 *
 * The ask exists for a dirty document alone. `confirmClosingDocument`'s on-state, which asks even
 * a clean close (`docmanager/src/widgetmanager.ts:478-487`), stays at the schema's default off
 * (`docmanager-extension/schema/plugin.json:125-130`): it guards a cheap keybinding close a touch
 * surface does not have, and every leave here already costs a deliberate tap.
 *
 * Leaving the workspace for the Spaces list runs through the same ask: only a dirty document
 * needs it, since `leaveWorkspace` drops every other entry, and the leave is the continuation of
 * the last answer - a Cancel never runs it, so a cancelled ask leaves nothing dropped.
 *
 * ```
 * val gate = rememberMainAreaCloseGate(backStack, tabs, openDocuments, openDocumentPaths)
 * TabbedDocumentPane(
 *   setup = TabbedDocumentPaneSetup(…),
 *   asks = TabbedDocumentPaneAsks(onCloseTab = gate.closeTab, onLeaveWorkspace = gate.leaveWorkspace, …),
 *   content = { … },
 * )
 * ```
 */
@Composable
fun rememberMainAreaCloseGate(
  backStack: MutableList<NavKey>,
  tabs: List<NavKey>,
  openDocuments: OpenDocuments,
  openDocumentPaths: Map<NavKey, String>,
): MainAreaCloseGate {
  val closing = remember { mutableStateListOf<PendingTabClose>() }
  val pending = closing.firstOrNull()
  if (pending != null) {
    PendingCloseAsk(
      pending = pending,
      onSave = {
        closing.remove(pending)
        backStack.closeMainAreaTab(pending.key, tabs)
        pending.onClosed()
      },
      onDiscard = {
        closing.remove(pending)
        pending.document.discardChanges()
        backStack.closeMainAreaTab(pending.key, tabs)
        pending.onClosed()
      },
      onCancel = { closing.remove(pending) },
    )
  }
  fun requestClose(key: NavKey, onClosed: () -> Unit) {
    val document = key.documentIn(openDocuments)
    if (document == null || !document.dirty.value) {
      backStack.closeMainAreaTab(key, tabs)
      onClosed()
      return
    }
    if (closing.isPending(key)) return
    closing += PendingTabClose(key, document, key.tabTitle(openDocuments, openDocumentPaths), onClosed)
  }
  val leaveThen: (() -> Unit) -> Unit = { onLeft ->
    leaveAfterAsking(backStack, tabs, openDocuments, ::requestClose, onLeft)
  }
  return MainAreaCloseGate(
    closeTab = { key -> requestClose(key) {} },
    leaveWorkspace = { leaveThen {} },
    leaveWorkspaceThen = leaveThen,
  )
}

/**
 * Leaves once the answers to the queued asks are done - the last one is what drops the workspace -
 * then runs [onLeft]. A Cancel never reaches either, so the continuation runs only on a real leave.
 */
private fun leaveAfterAsking(
  backStack: MutableList<NavKey>,
  tabs: List<NavKey>,
  openDocuments: OpenDocuments,
  requestClose: (NavKey, () -> Unit) -> Unit,
  onLeft: () -> Unit,
) {
  val dirtyTabs = tabs.filter { it.documentIn(openDocuments)?.dirty?.value == true }
  if (dirtyTabs.isEmpty()) return leaveNow(backStack, onLeft)
  var unanswered = dirtyTabs.size
  val onAnswered: () -> Unit = {
    unanswered--
    if (unanswered == 0) leaveNow(backStack, onLeft)
  }
  dirtyTabs.forEach { key -> requestClose(key, onAnswered) }
}

/** Leaves the workspace and runs the leave's continuation, once the dirty asks are answered. */
private fun leaveNow(backStack: MutableList<NavKey>, onLeft: () -> Unit) {
  backStack.leaveWorkspace()
  onLeft()
}

/** Whether this tab already has a question in the queue - the same ask does not join it twice. */
private fun List<PendingTabClose>.isPending(key: NavKey): Boolean = any { it.key == key }

/** The dirty tab's question, which writes the document before [onSave] runs. */
@Composable
private fun PendingCloseAsk(
  pending: PendingTabClose,
  onSave: () -> Unit,
  onDiscard: () -> Unit,
  onCancel: () -> Unit,
) {
  val document = pending.document
  SaveBeforeCloseDialog(
    name = pending.title,
    onSave = { document.saveNow { onSave() } },
    onDiscard = onDiscard,
    onCancel = onCancel,
  )
}

/**
 * The two acts that empty a main-area slot: close one tab, or leave the workspace, each asking
 * about a dirty document first. [leaveWorkspaceThen] is the same leave with a continuation that
 * runs only once the workspace has actually been left.
 */
class MainAreaCloseGate(
  val closeTab: (NavKey) -> Unit,
  val leaveWorkspace: () -> Unit,
  val leaveWorkspaceThen: (onLeft: () -> Unit) -> Unit,
)

/**
 * What a tab's close is still deciding - the entry, its document, the label the dialog names, and
 * what runs once the tab has closed (never on Cancel).
 */
private class PendingTabClose(val key: NavKey, val document: OpenDocument, val title: String, val onClosed: () -> Unit)

/** The path a tab names - a document's, live where the document registered, else the key's own. */
private fun NavKey.tabTitle(openDocuments: OpenDocuments, liveDocumentPaths: Map<NavKey, String>): String =
  documentIn(openDocuments)?.path?.substringAfterLast('/') ?: mainAreaTabTitle(liveDocumentPaths)
