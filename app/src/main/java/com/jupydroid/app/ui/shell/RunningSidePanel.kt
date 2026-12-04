package com.jupydroid.app.ui.shell

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation3.runtime.NavKey
import com.jupydroid.app.RunningTab
import com.jupydroid.app.SidePanel
import com.jupydroid.app.domain.port.KernelSessionModel
import com.jupydroid.app.domain.port.KernelSessions
import com.jupydroid.app.domain.port.TerminalGateway
import com.jupydroid.app.domain.port.TerminalSession
import com.jupydroid.extension.api.DocumentContribution
import com.jupydroid.extension.api.FocusRingIconButton
import kotlinx.coroutines.delay
import kotlin.time.Duration.Companion.seconds

/**
 * `jp-running-sessions` - **"Sessions and Tabs"**, `app.shell.add(running, 'left', {rank: 200})`
 * (`packages/running-extension/src/index.ts:98-122`): the open documents beside the kernel
 * sessions and terminals the server still holds, which is the panel that makes "my kernel died"
 * something a user can *see* rather than infer.
 *
 * Three collapsible sections in the reference's registration order - Open Tabs, Kernel Sessions,
 * Terminals - each a `Section` (`running/src/index.tsx`): its name is the accordion header, its
 * toolbar the bulk action drawn only while the section is open, and its rows are tap-to-open with
 * a trailing ✕ that ends the thing it names. The panel's own toolbar carries `refreshIcon`
 * ("Refresh List"), and the list polls while it is composed - the reference's
 * `Poll{interval: 10s, standby: 'when-hidden'}`, where "hidden" is simply not being on the rail.
 *
 * What is *not* here, on purpose: the reference's list/tree switch and "Shut Down Unused" (they
 * group kernels by spec over `GET api/kernels`, which is not in the contract),
 * per-row confirmations (the reference's `Item.shutdown` asks nothing), and synthesising a console
 * from a session row (the single `consoleSession` holder cannot - a console row reveals its tab
 * where one is open, the way `console:open` does).
 *
 * @param openTabs the main area's entries in opening order - `labShell.widgets('main')`.
 * @param onActivateTab `OpenTab.open()` - `labShell.activateById`.
 * @param onCloseTab `OpenTab.shutdown()` - `widget.close()`, through the caller's dirty gate.
 * @param saveAllEnabled whether any open tab's document owes a write - VS Code's
 *   `DirtyWorkingCopiesContext`.
 * @param onSaveAllTabs `workbench.action.files.saveAll`, which VS Code's Open Editors view draws
 *   beside Close All (vscode@3f3380c `contrib/files/browser/views/openEditorsView.ts`); jupyterlab's
 *   Open Tabs has no save. Unconfirmed, as there: a save loses nothing.
 * @param onOpenSession `running:kernel-open-session` - `docmanager:open`, or `console:open` for a
 *   console row (the caller decides, for the reason the class doc gives).
 * @param onOpenTerminal `terminal:open` - reattaches to the shell the server still holds.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RunningSidePanel(
  kernelSessions: KernelSessions,
  terminalGateway: TerminalGateway,
  openTabs: List<RunningTab>,
  onActivateTab: (NavKey) -> Unit,
  onCloseTab: (NavKey) -> Unit,
  saveAllEnabled: Boolean,
  onSaveAllTabs: () -> Unit,
  onOpenSession: (KernelSessionModel) -> Unit,
  onOpenTerminal: (TerminalSession) -> Unit,
  modifier: Modifier = Modifier,
  /** What an extension's tab is drawn with, for its row's glyph - see [tabIcon]. */
  documentContributions: List<DocumentContribution> = emptyList(),
  viewModel: RunningPanelViewModel = viewModel { RunningPanelViewModel(kernelSessions, terminalGateway) },
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  // `Poll{interval: 10s, standby: 'when-hidden'}` - composed *is* visible here, so cancelling the
  // effect when the rail switches away is the whole of the standby half.
  LaunchedEffect(viewModel) {
    while (true) {
      viewModel.refresh()
      delay(POLL_INTERVAL)
    }
  }
  // Section folds are the reference's accordion state, which it persists in a StateDB - saved
  // here so a rotation keeps the fold rather than re-opening everything.
  var collapsed by rememberSaveable { mutableStateOf(listOf<String>()) }
  var pendingBulk by remember { mutableStateOf<PendingBulk?>(null) }
  val setCollapsed: (List<String>) -> Unit = { collapsed = it }
  val askBulk: (PendingBulk) -> Unit = { pendingBulk = it }
  val sessions = state.sessions
  val terminals = state.terminals

  /** One row per open tab; the glyph is the tab's own - `OpenTab.icon()` is `widget.title.icon`. */
  @Composable
  fun OpenTabRows(tabs: List<RunningTab>) {
    tabs.forEach { tab ->
      RunningRow(
        icon = tabIcon(tab.key, documentContributions),
        label = tab.title,
        detail = null,
        openDescription = "Open tab: ${tab.title}",
        shutdownDescription = "Close: ${tab.title}",
        onOpen = { onActivateTab(tab.key) },
        onShutdown = { onCloseTab(tab.key) },
      )
    }
  }

  /** Save All ahead of Close All, VS Code's order in Open Editors' title. */
  @Composable
  fun OpenTabsSection(tabs: List<RunningTab>) {
    val closeAll: () -> Unit = {
      val keys = tabs.map(RunningTab::key)
      askBulk(
        PendingBulk("Close All?", "Are you sure you want to close all open tabs?", "Close All") {
          keys.forEach(onCloseTab)
        },
      )
    }
    val saveAll: @Composable () -> Unit = {
      SectionActionButton("Save All", OPEN_TABS_SECTION, enabled = saveAllEnabled, onClick = onSaveAllTabs)
    }
    RunningSection(
      title = OPEN_TABS_SECTION,
      collapsed = collapsed,
      onToggle = { setCollapsed(collapsed.toggled(OPEN_TABS_SECTION)) },
      bulkLabel = "Close All",
      bulkEnabled = tabs.isNotEmpty(),
      onBulk = closeAll,
      leadingAction = saveAll,
    ) { OpenTabRows(tabs) }
  }

  /** The kernel sessions the server still holds, with the `(kernelId)` detail its list mode draws. */
  @Composable
  fun KernelSessionRows(activeSessions: List<KernelSessionModel>) {
    activeSessions.forEach { session ->
      RunningRow(
        icon = sessionIcon(session),
        label = session.name,
        detail = session.kernelId?.let { "(${it.substringBefore('-')})" },
        openDescription = "Open kernel session: ${session.name}",
        shutdownDescription = "Shut Down Kernel: ${session.name}",
        onOpen = { onOpenSession(session) },
        onShutdown = { viewModel.shutdownSession(session) },
      )
    }
  }

  @Composable
  fun KernelSessionsSection(activeSessions: List<KernelSessionModel>) {
    val count = sessions.size
    val shutDownAll: () -> Unit = {
      val body = kernelShutdownAllText(count)
      askBulk(PendingBulk("Shut Down All?", body, "Shut Down All", viewModel::shutdownAllSessions))
    }
    RunningSection(
      title = KERNEL_SESSIONS_SECTION,
      collapsed = collapsed,
      onToggle = { setCollapsed(collapsed.toggled(KERNEL_SESSIONS_SECTION)) },
      bulkLabel = "Shut Down All",
      bulkEnabled = activeSessions.isNotEmpty(),
      onBulk = shutDownAll,
    ) { KernelSessionRows(activeSessions) }
  }

  /** One row per terminal, named by the path `terminals/` gives it. */
  @Composable
  fun TerminalRows(shells: List<TerminalSession>) {
    shells.forEach { terminal ->
      RunningRow(
        icon = Icons.Filled.Terminal,
        label = "terminals/${terminal.name}",
        detail = null,
        openDescription = "Open terminal: terminals/${terminal.name}",
        shutdownDescription = "Shut Down: terminals/${terminal.name}",
        onOpen = { onOpenTerminal(terminal) },
        onShutdown = { viewModel.closeTerminal(terminal) },
      )
    }
  }

  @Composable
  fun TerminalsSection(shells: List<TerminalSession>) {
    val shutDownAll: () -> Unit = {
      val body = "Are you sure you want to permanently shut down all running terminals?"
      askBulk(PendingBulk("Shut Down All?", body, "Shut Down All", viewModel::shutdownAllTerminals))
    }
    RunningSection(
      title = TERMINALS_SECTION,
      collapsed = collapsed,
      onToggle = { setCollapsed(collapsed.toggled(TERMINALS_SECTION)) },
      bulkLabel = "Shut Down All",
      bulkEnabled = shells.isNotEmpty(),
      onBulk = shutDownAll,
    ) { TerminalRows(shells) }
  }

  SideBarScaffold(
    modifier = modifier,
    topBar = { RunningTopBar(viewModel::refresh) },
  ) { padding ->
    Column(modifier = Modifier.padding(padding).fillMaxWidth().verticalScroll(rememberScrollState())) {
      OpenTabsSection(openTabs)
      KernelSessionsSection(sessions)
      TerminalsSection(terminals)
    }
  }

  val bulk = pendingBulk
  if (bulk == null) return
  BulkConfirmationDialog(
    pending = bulk,
    onConfirm = {
      pendingBulk = null
      bulk.run()
    },
    onDismiss = { pendingBulk = null },
  )
}

/** The panel's bar, with the refresh that asks the server again. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RunningTopBar(onRefresh: () -> Unit) {
  TopAppBar(
    colors = sideBarTopAppBarColors(),
    title = { Text(SidePanel.RUNNING.label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
    actions = { RunningRefreshButton(onRefresh) },
  )
}

@Composable
private fun RunningRefreshButton(onRefresh: () -> Unit) {
  FocusRingIconButton(
    onClick = onRefresh,
    modifier = Modifier.semantics { contentDescription = "Refresh list" },
  ) {
    Icon(Icons.Filled.Refresh, contentDescription = null)
  }
}

private const val OPEN_TABS_SECTION = "Open Tabs"

/**
 * The reference's section name is `Kernels` (`kernels.tsx:272`) because it lists *kernels* grouped
 * by spec - which needs `GET api/kernels`, not in the contract. These rows are sessions, and
 * so the section is named after sessions.
 */
private const val KERNEL_SESSIONS_SECTION = "Kernel Sessions"

private const val TERMINALS_SECTION = "Terminals"

/** `Poll`'s own cadence - `interval: 10_000` on the session manager's `refreshRunning`. */
private val POLL_INTERVAL = 10.seconds
