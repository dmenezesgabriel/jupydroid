package com.jupydroid.app.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.Icon
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import com.jupydroid.app.ContributedDocument
import com.jupydroid.app.Explorer
import com.jupydroid.app.Launcher
import com.jupydroid.app.OpenDocuments
import com.jupydroid.app.SpacesHome
import com.jupydroid.app.activateMainAreaTab
import com.jupydroid.app.documentIn
import com.jupydroid.app.documentOpening
import com.jupydroid.app.launcherIsClosable
import com.jupydroid.app.moveToSidePanel
import com.jupydroid.app.runningTabTitle
import com.jupydroid.app.sidePanelMoveOf
import com.jupydroid.app.theme.chromePalette
import com.jupydroid.extension.api.FocusRingIconButton

/**
 * The strip itself: one tab per main-area entry, in [tabs] order - **opening order**, because a
 * Lumino tab's click changes `currentWidget` and nothing else. The row scrolls when they
 * overflow - the reference's `flex: 0 1 216px` shrunk to a fair share, floored so a tab stays a
 * touch target.
 */
@Composable
internal fun MainAreaTabStrip(reading: MainAreaTabStripReading, asks: MainAreaTabStripAsks) {
  val backStack = reading.backStack
  val openDocuments = reading.openDocuments
  val liveDocumentPaths = reading.liveDocumentPaths
  val liveTabTitles = reading.liveTabTitles
  val tabs = reading.tabs
  val twoPane = reading.twoPane
  val documentContributions = reading.documentContributions
  val onCloseTab = asks.onCloseTab
  val onLeaveWorkspace = asks.onLeaveWorkspace
  val onShowSidePanel = asks.onShowSidePanel
  val onRenameTab = asks.onRenameTab
  val onSaveTabAs = asks.onSaveTabAs
  val onRevertTab = asks.onRevertTab
  val onDuplicateTab = asks.onDuplicateTab
  val onDeleteTab = asks.onDeleteTab
  val onSaved = asks.onSaved
  val chrome = chromePalette
  // The Up arrow's label and the close it runs are named at the function's own level: written in
  // the row's content block each was a level deeper (`principle-flat-methods`).
  val beneath = backStack.dropLast(1)
  val upLabel = upDestinationLabel(beneath.lastOrNull(), openDocuments, liveDocumentPaths, liveTabTitles)
  val closeTop: () -> Unit = { onCloseTab(backStack.last()) }
  val top = backStack.lastOrNull()
  val active = top?.takeIf { it in tabs }
  val activeTitle = active?.let { tab -> tab.runningTabTitle(openDocuments, liveDocumentPaths, liveTabTitles) }
  val activeDocument = active?.let { tab -> tab.documentIn(openDocuments) }

  /**
   * `moveChat` from the main area, or null for a tab whose contribution gives no side panel to move
   * to. Returned rather than written inline: two nested `let`s put the answer three levels down.
   */
  fun sidePanelMove(tab: NavKey): (() -> Unit)? {
    val document = tab as? ContributedDocument
    val move = document?.let(documentContributions::sidePanelMoveOf)
    if (document == null || move == null) return null
    return { backStack.moveToSidePanel(document, move, twoPane, onShowSidePanel, onCloseTab) }
  }
  BoxWithConstraints(
    modifier = Modifier
      .fillMaxWidth()
      .background(chrome.tabStripBackground)
      .bottomBorder(chrome.tabStripBorder)
      // The strip is the detail pane's topmost thing - the status bar is the window's, and
      // without its inset the strip draws *behind* it and the system window eats the taps.
      // The document below is told the top inset is spent by [TabbedDocumentPane], because this
      // padding consumes only for the strip's own children (`EditorTopBar` draws bare in tests).
      .windowInsetsPadding(TopAppBarDefaults.windowInsets)
      .semantics { contentDescription = TAB_STRIP },
  ) {
    // `flex: 0 1 var(--jp-private-horizontal-tab-width)` - a 216px basis that shrinks to a fair
    // share and never grows. Below the floor the row overflows and the scroll takes over.
    val share = tabShare(maxWidth, tabs.size)

    /** The reveal requester, attached only to the tab the strip reveals. */
    fun revealedFor(tab: NavKey, requester: BringIntoViewRequester): Modifier {
      val attach = Modifier.bringIntoViewRequester(requester)
      return attach.takeIf { active == tab } ?: Modifier
    }

    /** One tab: its glyph, its live label, its close, and the menu a long press opens. */
    @Composable
    fun TabItem(tab: NavKey, tabWidth: Dp, revealActive: BringIntoViewRequester) {
      val document = tab.documentIn(openDocuments)
      // `widgetsRightOf` (jupyterlab@7f0e690 `packages/application-extension/src/index.tsx`): the
      // tabs after this one, in the strip's opening order.
      val atThisAndAfter = tabs.dropWhile { it != tab }
      val toTheRight = atThisAndAfter.drop(1)
      val tabReading = MainAreaTabReading(
        icon = tabIcon(tab, documentContributions),
        // Live wins over static, in both its forms: a document's current path (`title.label`
        // follows `context.path`) and a terminal's reported OSC title (`title.label` again -
        // `widget.ts:487`). A rename landed while the document sat in the background still
        // renames its tab the same way. Shared with the Running panel's Open Tabs row - it is
        // the same `title.label`.
        title = tab.runningTabTitle(openDocuments, liveDocumentPaths, liveTabTitles),
        document = document,
        active = active == tab,
        // `main.title.closable = widgets('main').length > 1` - the lone launcher earns no close.
        closable = tab !is Launcher || backStack.launcherIsClosable(),
        // `docmanager:rename` only exists for what has a path (`document-title` tabs).
        renameable = tab.documentOpening() != null,
        width = tabWidth,
        canCloseOthers = tabs.size > 1,
        canCloseRight = toTheRight.isNotEmpty(),
      )
      val tabAsks = remember(
        tab,
        backStack,
        tabs,
        twoPane,
        documentContributions,
        onCloseTab,
        onShowSidePanel,
        onRenameTab,
        onSaveTabAs,
        onRevertTab,
        onDuplicateTab,
        onDeleteTab,
      ) {
        MainAreaTabAsks(
          onActivate = { backStack.activateMainAreaTab(tab) },
          onClose = { onCloseTab(tab) },
          // A `widget.close()` per sibling, as the reference's two commands do: each goes through
          // the close gate, so a dirty one still asks and the rest close around it (ADR-0103).
          onCloseOthers = { (tabs - tab).forEach(onCloseTab) },
          onCloseRight = { toTheRight.forEach(onCloseTab) },
          onRename = { onRenameTab(tab) },
          onSaveAs = { onSaveTabAs(tab) },
          onRevert = { onRevertTab(tab) },
          onDuplicate = { onDuplicateTab(tab) },
          onDelete = { onDeleteTab(tab) },
          onMoveToSidePanel = sidePanelMove(tab),
        )
      }
      MainAreaTab(tabReading, tabAsks, revealedFor(tab, revealActive))
    }

    /**
     * The scrollable row, measured against what the fixed controls beside it leave - see
     * `TAB_MIN_WIDTH` for the floor and why the active tab is revealed after the frame.
     */
    @Composable
    fun ScrollingTabs(modifier: Modifier) {
      val awaitFrame: (Long) -> Unit = {}
      BoxWithConstraints(modifier = modifier) {
        val tabWidth = tabWidthIn(share, maxWidth)
        val revealActive = remember { BringIntoViewRequester() }
        LaunchedEffect(active, tabs.size, tabWidth, twoPane) {
          withFrameNanos(awaitFrame)
          revealActive.bringIntoView()
        }
        /** Every tab in opening order, at the width the row gives it. */
        @Composable
        fun TabRows() {
          tabs.forEach { tab -> TabItem(tab, tabWidth, revealActive) }
        }

        Row(modifier = Modifier.horizontalScroll(rememberScrollState())) {
          TabRows()
        }
      }
    }

    Row(modifier = Modifier.fillMaxWidth()) {
      // The one-pane Up affordance - fixed ahead of the scrollable tabs so it never scrolls
      // away, and present only while something sits beneath to return to. Its label names the
      // destination rather than saying "Back", which is the system bar's own button.
      StripEdgeButton(
        visible = !twoPane && backStack.size > 1,
        icon = Icons.AutoMirrored.Filled.ArrowBack,
        description = upLabel,
        onClick = closeTop,
      )
      ScrollingTabs(Modifier.weight(1f))
      // Fixed behind the scrolling tabs as the Up arrow is fixed ahead of them, so neither ever
      // scrolls away. The strip's own height rather than an `IconButton`'s 48dp, which would
      // make the strip taller at two panes than its tabs are.
      ActiveTabReload(
        title = activeTitle.orEmpty(),
        document = activeDocument,
        height = TAB_HEIGHT + ACTIVE_EDGE,
        modifier = Modifier.align(Alignment.CenterVertically),
      )
      ActiveTabSave(
        title = activeTitle.orEmpty(),
        document = activeDocument,
        height = TAB_HEIGHT + ACTIVE_EDGE,
        modifier = Modifier.align(Alignment.CenterVertically),
        onSaved = onSaved,
      )
      // The way out to the Spaces list, at the width where this strip is the window's only chrome
      // and no rail is beside it. The Up arrow's 48dp `IconButton` is already in this row at one
      // pane, so the strip is no taller for it.
      StripEdgeButton(
        visible = !twoPane,
        icon = Icons.Filled.Home,
        description = LEAVE_WORKSPACE,
        onClick = onLeaveWorkspace,
      )
    }
  }
}

/**
 * What the one-pane arrow says it returns to - the entry **beneath** the top, named the way the
 * tabs name themselves: the browser is "files", the Spaces home "Spaces", a document its live
 * title, a terminal its OSC title or "Terminal N". Destination-named because bare "Back" is the
 * system bar's own button and TalkBack deserves "back to *what*" (`DocumentDismissAction`'s old
 * labels, moved here with the affordance).
 */
private fun upDestinationLabel(
  beneath: NavKey?,
  openDocuments: OpenDocuments,
  liveDocumentPaths: Map<NavKey, String>,
  liveTabTitles: Map<NavKey, String>,
): String {
  if (beneath == null) return "Back"
  val fixed = fixedUpLabel(beneath)
  // `runningTabTitle` is the strip's own resolution of a tab's label - the live document's name,
  // then the terminal's OSC title, then the key's noun - so a document returns to what its tab says.
  return fixed ?: "Back to " + beneath.runningTabTitle(openDocuments, liveDocumentPaths, liveTabTitles)
}

/** The entries the strip names itself; null for a key that names a document. */
private fun fixedUpLabel(beneath: NavKey): String? {
  if (beneath is Explorer) return "Back to files"
  return "Back to Spaces".takeIf { beneath == SpacesHome }
}

/**
 * A strip control drawn only while its act is reachable - ahead of the tabs for the one-pane Up
 * arrow, behind them for the way out to the Spaces list.
 */
@Composable
private fun StripEdgeButton(visible: Boolean, icon: ImageVector, description: String, onClick: () -> Unit) {
  if (!visible) return
  FocusRingIconButton(onClick = onClick) {
    Icon(imageVector = icon, contentDescription = description)
  }
}

/** [maxWidth] shared between [count] tabs, or the full width while the strip holds none. */
private fun tabShare(maxWidth: Dp, count: Int): Dp {
  if (count == 0) return TAB_MAX_WIDTH
  return maxWidth / count
}

/** A tab's width: the strip's fair [share], floored and capped, and never wider than [rowWidth]. */
private fun tabWidthIn(share: Dp, rowWidth: Dp): Dp {
  val capped = share.coerceIn(TAB_MIN_WIDTH, TAB_MAX_WIDTH)
  return capped.coerceAtMost(rowWidth)
}

private const val TAB_STRIP = "Tab strip"

/** `--jp-private-horizontal-tab-width` (`tabs.css:10`) - a tab's width before it must share. */
private val TAB_MAX_WIDTH = 216.dp

/**
 * The fair-share floor: `flex 0 1` shrinks a tab to this and the row scrolls beneath it, which is
 * what the Lumino strip does once its content outgrows the bar. JupyterLab sets none on a horizontal
 * tab (`min-width: 0`), so the number is ours: the close's press reaches 40dp in from a tab's right
 * edge (its 24dp slot, the 4dp the row pads, and the 12dp Compose widens the area by, ADR-0142), and
 * a tab's middle must sit a touch slop (8dp) clear of that, so `w / 2 <= w - 40 - 8` and `w >= 96`.
 * At 80dp the middle was the close's boundary: a tap there closed the tab and a long press opened no
 * menu (`TabMiddlePressTest`).
 */
private val TAB_MIN_WIDTH = 96.dp
