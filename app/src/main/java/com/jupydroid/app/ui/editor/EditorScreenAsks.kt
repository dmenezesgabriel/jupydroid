package com.jupydroid.app.ui.editor

import androidx.compose.runtime.Immutable

/**
 * What one notebook entry asks of the shell: the nine acts that leave the screen, as one value.
 *
 * [EditorScreen] took these beside its dependency set. They are a value of their own rather than
 * part of [EditorScreenSetup] because the two change for different reasons - a port the screen
 * reads a document through is not an act the tab strip above it answers - and because five of the
 * nine are bound where the destination holds the stack, the console and the strip, so one holder of
 * both would make the twenty-seven values unequal every time one of the five is rebuilt (ADR-0239,
 * ADR-0240, ADR-0241).
 *
 * **Values only, and every act a caller already holds**, so two wirings of one entry compare equal.
 * The five with a default are the ones a caller may leave unwired, and the default is one value, as
 * [EditorCellAsks]' are.
 *
 * ```
 * EditorScreen(asks = EditorScreenAsks(onBack = { backStack.remove(editor) }, …), setup = …)
 * ```
 */
@Immutable
data class EditorScreenAsks(
  /**
   * `toc:show-panel`, whose whole body there is `labShell.activateById(toc.id)`
   * (`packages/toc-extension/src/index.ts:161-172`): it *activates* the shell's panel and nothing
   * else. **Null when the shell has no side area** - on a compact window the notebook's own menu
   * shows the overlay instead, which is the narrow adaptation of a sidebar this app has always had.
   */
  val onShowTableOfContents: (() -> Unit)?,
  /** [onShowTableOfContents]'s own rule, for the debugger's side panel - see [SidePanel.DEBUGGER]. */
  val onShowDebugger: (() -> Unit)?,
  /**
   * A breadcrumb segment was tapped: browse that folder (`""` is the workspace root).
   *
   * `filebrowser` is a different `NavEntry` with its own `ViewModel`, so this cannot reach it -
   * but unlike the outline, which flows *sideways*, this flows **down** from the entries' common
   * parent and needs nothing but the state `MainNavigation` hoists. See [EditorTopBar].
   */
  val onGoToFolder: (String) -> Unit,
  /**
   * A workspace link was tapped and named a file: open it, as the browser would (`openDocument`).
   *
   * No-op where nothing above offers it, as [onOpenConsole] is.
   */
  val openDocument: (String) -> Unit = {},
  /** The way out of this document - through `SaveBeforeCloseGate` in the screen, never direct. */
  val onBack: () -> Unit,
  /**
   * `notebook:create-console` - a Console session sharing this notebook's own kernel,
   * handed the session `NotebookKernel.attachConsole()` mints so the caller can push it wherever a
   * Console screen is reached from - see `MainNavigation`.
   */
  val onOpenConsole: (NotebookKernelSession) -> Unit = {},
  /**
   * `docmanager:save-as` (`Ctrl`+`Shift`+`S`): the copy's path is the shell's ask - the tab
   * strip's `onSaveTabAs` - so the chord climbs out as this callback rather than reaching the
   * dialog through the ViewModel. No-op where nothing above offers it, as [onOpenConsole] is.
   */
  val onSaveAs: () -> Unit = {},
  /**
   * Reports where the notebook lives *now*, because a rename moves it.
   *
   * The navigation key keeps the path the editor was opened under - replacing it would re-create
   * the entry and throw the editor's state away. The reference has the same split: a `Context`
   * holds the live path and `_contextsForPath` looks up by that, never by the path a widget was
   * created with.
   */
  val onNotebookMoved: (String) -> Unit = {},
  /** Consumed once, the way `browseRequest` is - see [EditorScreenSetup.reveal]'s effect. */
  val onRevealHandled: () -> Unit = {},
)
