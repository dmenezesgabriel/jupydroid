package com.jupydroid.app.ui.explorer

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.jupydroid.app.domain.model.RecentDocument
import com.jupydroid.app.domain.model.Space
import com.jupydroid.app.domain.model.WorkspaceEntry
import com.jupydroid.app.domain.model.WorkspaceEntryKind
import com.jupydroid.app.domain.model.parentDirectory
import com.jupydroid.app.domain.model.shownWhileBrowsing
import com.jupydroid.app.domain.port.ExplorerSettingsRepository
import com.jupydroid.app.domain.port.KernelSpecs
import com.jupydroid.app.domain.port.NotebookRepository
import com.jupydroid.app.domain.port.RecentDocumentsRepository
import com.jupydroid.app.domain.port.WorkspaceFiles
import com.jupydroid.app.domain.port.WorkspaceRepository
import com.jupydroid.app.theme.Spacing
import com.jupydroid.app.theme.chromePalette
import com.jupydroid.app.ui.Breadcrumb
import com.jupydroid.app.ui.OverwriteFileDialog
import com.jupydroid.app.ui.relativeTime
import com.jupydroid.extension.api.DeleteFileDialog
import com.jupydroid.extension.api.FocusRingDropdownMenuItem
import com.jupydroid.extension.api.RenameFileDialog
import com.jupydroid.extension.api.glyphBesideText
import kotlinx.coroutines.delay
import java.time.Instant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * The workspace, one directory at a time.
 *
 * JupyterLab's file browser is a single pane with a breadcrumb above it, not an expanding tree
 * (`packages/filebrowser`), and that is the shape a phone wants for the same reason it suits a
 * narrow sidebar: indentation would spend the width the names need.
 *
 * ```
 * ExplorerScreen(workspaceRepository, workspaceFiles, onOpenFile = { backStack.openNotebook(it.path) })
 * ```

 * @param onBack how to leave, or null when there is nowhere to leave to. Recents pushes the
 *   explorer today and the explorer becomes the root once Recents is a section of it; the arrow
 *   follows that rather than being drawn unconditionally.
 */
@Composable
fun ExplorerScreen(
  workspaceRepository: WorkspaceRepository,
  workspaceFiles: WorkspaceFiles,
  notebookRepository: NotebookRepository,
  /** The entered Space's kernelspec catalogue, asked for the default a new notebook records. */
  kernelSpecs: KernelSpecs,
  /** The entered Space. */
  space: Space,
  recentDocuments: RecentDocumentsRepository,
  /**
   * Where the Recents section's collapse lives between launches - the reference stores a view's
   * `collapsed` on every change (`viewContainerModel.ts:456-461`), so this is parity rather than a
   * convenience.
   */
  explorerSettings: ExplorerSettingsRepository,
  onOpenFile: (WorkspaceEntry) -> Unit,
  onOpenRecent: (String) -> Unit = {},
  /**
   * The document open in the pane beside this one, so its row can say so - or null when the
   * browser has the window to itself.
   *
   * The reference does the same from `_onActivateRequested`: the browser selects the row for the
   * document that was just activated, and **only when it is in the directory being browsed**
   * (`listing.ts:2761-2770`, which returns early when `dirname !== this._model.path`). Comparing
   * whole paths is that same rule said once, since every entry carries its full path.
   */
  openDocumentPath: String? = null,
  /**
   * A folder this screen has been asked to browse from outside its own entry, or null.
   *
   * The open document's breadcrumb is the one caller. It cannot reach this
   * `ExplorerViewModel` - a different `NavEntry` owns it - so the request arrives from the
   * navigation above both, which is the same route `docmanager:open` takes in reverse.
   */
  browseRequest: String? = null,
  /** The request has been acted on, so it is not replayed on the next recomposition. */
  onBrowseRequestHandled: () -> Unit = {},
  /**
   * Reports the directory this screen is showing, every time it changes - the launcher's `cwd`,
   * which the reference keeps live (`ILauncher.cwd` is bound to the filebrowser's path), held by
   * the navigation above both entries since neither can reach the other's ViewModel.
   */
  onBrowsedDirectory: (String) -> Unit = {},
  onBack: (() -> Unit)? = null,
  modifier: Modifier = Modifier,
  viewModel: ExplorerViewModel =
    viewModel { ExplorerViewModel(workspaceRepository, workspaceFiles, notebookRepository, kernelSpecs, space) },
  /**
   * The Recents section's own state holder - a record of what was opened, which is `docmanager`'s
   * in the reference and never `filebrowser`'s. Two here because they are two things, not because
   * a screen may only have one.
   */
  recentsViewModel: RecentsViewModel = viewModel { RecentsViewModel(recentDocuments, explorerSettings) },
) {
  val state by viewModel.uiState.collectAsStateWithLifecycle()
  val recentsState by recentsViewModel.uiState.collectAsStateWithLifecycle()
  // How much of the history this directory shows, decided where the directory is known: a recents
  // list is not a property of the folder you are standing in, and the reference's own surfaces are
  // global - a File menu submenu and a sidebar panel - never per-directory.
  val recents = recentsState.documents.shownWhileBrowsing(state.path)
  // The entry whose name is being typed, held here rather than in the row: a `DropdownMenu` item
  // that opened its own dialog would take it down with itself the moment it dismissed.
  var renaming by remember { mutableStateOf<WorkspaceEntry?>(null) }
  var deleting by remember { mutableStateOf<WorkspaceEntry?>(null) }
  // Read once per listing rather than per row, so every row on screen is aged against the same
  // instant - otherwise two files written together can read as different ages.
  val now = remember(state.path, state.entries) { Instant.now() }
  val listing = rememberLazyListState()

  // Both, because both go stale for the same reason and at the same moment: the workspace is
  // shared, so a file a recent names can be gone without this app having done anything.
  //
  // `remember`ed, and that is not decoration: [KeepTheListingFresh] keys its `LaunchedEffect` on
  // this lambda, so a fresh instance per recomposition would restart the poll every time - and a
  // poll that restarts calls `refresh()` on its first line. A method reference could be left to
  // the compiler's own lambda memoisation; a lambda capturing two view models is not worth
  // depending on it for.
  val refreshBothLists = remember(viewModel, recentsViewModel) {
    {
      viewModel.refresh()
      recentsViewModel.revalidate()
    }
  }
  KeepTheListingFresh(refreshBothLists)

  // The launcher's cwd - reported rather than pulled, since the launcher's own entry cannot reach
  // this one's ViewModel (`browseRequest`'s doc comment is the same wiring in reverse).
  LaunchedEffect(state.path) { onBrowsedDirectory(state.path) }

  // Consumed rather than merely read: without clearing it, a request satisfied once would re-fire
  // every time this screen recomposed and pin the browser to that folder.
  LaunchedEffect(browseRequest) {
    browseRequest?.let {
      viewModel.goTo(it)
      onBrowseRequestHandled()
    }
  }

  // A created row can land anywhere, because the listing is ordered by name - so it is brought
  // into view rather than left below the fold, which is audit A3 on this surface.
  BringCreatedItemIntoView(
    justCreated = state.justCreated,
    entries = state.entries,
    itemsAboveTheListing = itemsAboveTheListing(recents.size, recentsState.collapsed),
    listing = listing,
  )

  // Back climbs the workspace before it leaves the screen, which is `filebrowser:go-up` - the
  // reference binds Backspace to the same thing. Enabled only when there is a parent, so at the
  // root back still means "leave", and nothing swallows it.
  BackHandler(enabled = state.canGoUp) { viewModel.goTo(state.path.parentDirectory()) }

  Scaffold(
    modifier = modifier.fillMaxSize(),
    // The explorer is the shell's `sideBar`, whichever pane it is drawn in - so it states
    // `sideBar.background` rather than inheriting `Scaffold`'s `colorScheme.background`, which is
    // the document's page.
    containerColor = chromePalette.sideBarBackground,
    topBar = {
      FilesBar(
        onBack = onBack,
        onCreate = viewModel::create,
      )
    },
  ) { padding ->
    /**
     * The browser's body: the breadcrumb, then one `LazyColumn` for both sections, through the
     * item/items DSL - a second scrollable nested in the same direction is what Compose forbids
     * outright, and the guidance is to consolidate rather than to give the inner one a height.
     */
    @Composable
    fun Listing() {
      Column(modifier = Modifier.padding(padding)) {
        Breadcrumb(crumbs = state.crumbs, onGoTo = viewModel::goTo)
        HorizontalDivider()
        ExplorerError(state.error)
        /**
         * The listing's items: one row per entry, keyed by path - a workspace entry's identity and
         * a String, so it survives the Bundle round trip Compose needs for state restoration - and
         * content-typed by kind, so a folder row and a file row reuse separate composition pools
         * rather than each other's.
         */
        val openRecent: (RecentDocument) -> Unit = { document ->
          recentsViewModel.open(document, onFolder = viewModel::goTo, onDocument = onOpenRecent)
        }
        fun LazyListScope.workspaceListing() {
          recentsSection(
            recents = recents,
            collapsed = recentsState.collapsed,
            onToggle = recentsViewModel::toggle,
            // A folder moves *this* browser and a document goes to an editor above - the split the
            // reference's own `openRecent` makes, kept out of the composable by being the section's
            // to decide and only wired here.
            onOpen = openRecent,
            onClear = recentsViewModel::clear,
          )
          items(state.entries, key = { it.path }, contentType = { it.kind }) { entry ->
            EntryRow(
              entry = entry,
              now = now,
              isOpen = entry.path == openDocumentPath,
              onOpen = { viewModel.open(entry, onOpenFile) },
              onRename = { renaming = entry },
              onDelete = { deleting = entry },
            )
          }
        }
        LazyColumn(state = listing, modifier = Modifier.fillMaxSize()) {
          workspaceListing()
        }
      }
    }

    Listing()
  }

  renaming?.let { entry ->
    val folder = entry.kind == WorkspaceEntryKind.DIRECTORY
    RenameFileDialog(
      currentTitle = entry.name,
      heading = "Rename folder".takeIf { folder } ?: "Rename file",
      onConfirm = { name ->
        renaming = null
        viewModel.rename(entry, name)
      },
      onDismiss = { renaming = null },
    )
  }

  // Asked before anything goes, and the question names what would go: `DirListing.delete` puts
  // this in front of `_delete`, never after it.
  deleting?.let { entry ->
    DeleteFileDialog(
      name = entry.name,
      onDelete = {
        deleting = null
        viewModel.delete(entry)
      },
      onDismiss = { deleting = null },
    )
  }

  // Only a name already taken gets here: the repository refuses everything else outright, exactly
  // as `renameFile` rethrows anything that is not a 409.
  state.nameTaken?.let { name ->
    OverwriteFileDialog(
      name = name,
      onOverwrite = { viewModel.answerOverwrite(accepted = true) },
      onDismiss = { viewModel.answerOverwrite(accepted = false) },
    )
  }
}

/**
 * Re-lists while the screen is in front of someone, and stops when it is not.
 *
 * **The workspace is shared, so the listing goes stale without this app doing anything.** It is
 * the kernel's `HOME`, so a cell calling `open(..., 'w')` writes into the directory
 * being browsed, and an editor writes the notebook a row names. The reference answers exactly this
 * with a poll: `FileBrowserModel` runs `cd('.')` on a `Poll` at `DEFAULT_REFRESH_INTERVAL = 10000`
 * with `standby: 'when-hidden'` (`packages/filebrowser/src/model.ts:26,97-106`). Its own
 * `fileChanged` signal is not enough and never was - it only reports changes the *client* made,
 * which is why the poll exists beside it. Our equivalent of that signal is `relistAfter`, which
 * already re-lists after this app's own create, rename and delete.
 *
 * **`standby: 'when-hidden'` is `RESUMED` here**, and that is the mobile half of the adaptation: a
 * phone that kept polling in the background would spend a wakeup every ten seconds on a listing
 * nobody is looking at. `repeatOnLifecycle` cancels the loop at `ON_PAUSE` and starts a fresh one
 * at `ON_RESUME`, so coming back also refreshes immediately - which is the case `a6` and
 * `import-view-intent` needed and the reason this replaced a resume-only effect rather than joining it.
 *
 * **Not adapted: the reference's `backoff: true, max: 300000`.** That backs off a failing *HTTP*
 * poll against a server that may be down. Ours is a `listFiles` on this app's own storage; the one
 * way it fails is the directory being removed underneath, which `goTo` already reports while
 * leaving the view where it was, and which a later tick recovers from on its own.
 */
@Composable
private fun KeepTheListingFresh(refresh: () -> Unit) {
  val lifecycleOwner = LocalLifecycleOwner.current
  LaunchedEffect(lifecycleOwner, refresh) {
    lifecycleOwner.repeatOnLifecycle(Lifecycle.State.RESUMED) { refreshWhileResumed(refresh) }
  }
}

/** Polls while the screen is resumed; leaving the state cancels the loop (`repeatOnLifecycle`). */
private suspend fun refreshWhileResumed(refresh: () -> Unit) {
  while (true) {
    refresh()
    delay(EXPLORER_REFRESH_INTERVAL)
  }
}

/**
 * Scrolls a newly created row into view, once.
 *
 * The index has to count what sits *above* the listing, because the Recents section's items are in
 * the same `LazyColumn` - see [itemsAboveTheListing]. Off-by-one here would scroll to a neighbour,
 * which looks like the bug it is fixing.
 */
@Composable
private fun BringCreatedItemIntoView(
  justCreated: String?,
  entries: List<WorkspaceEntry>,
  itemsAboveTheListing: Int,
  listing: LazyListState,
) {
  LaunchedEffect(justCreated, entries) {
    val at = entries.indexOfFirst { it.path == justCreated }
    if (justCreated == null || at < 0) return@LaunchedEffect
    listing.animateScrollToItem(itemsAboveTheListing + at)
  }
}

/**
 * How much of the row's foreground its time is drawn with: vscode's `.label-description` is the
 * label at `opacity: .7`, not a colour of its own (`iconlabel.css:66-69` at `3f3380c668d`).
 */
private const val DESCRIPTION_ALPHA = 0.7f

internal const val ENTRY_ROW_ICON_TAG = "Entry row icon"

/**
 * A listing or recent row's file and folder icon at the default font scale: Material's `Icon` default, which is
 * what both rows drew before. It grows with the row's name from there (`glyphBesideText`).
 */
internal val LISTING_ROW_ICON = 24.dp

/**
 * One entry: an icon that says what it is, and its name.
 *
 * The icon carries the kind for a scanning eye and its `contentDescription` carries it for a
 * screen reader, which is the same split the reference makes between its file-type icons and the
 * `data-isdir` its own menu selectors read.
 */
@Composable
private fun EntryRow(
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
private fun EntryActionsMenu(expanded: Boolean, onDismiss: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit) {
  DropdownMenu(expanded = expanded, onDismissRequest = onDismiss) {
    FocusRingDropdownMenuItem(text = { Text("Rename") }, onClick = onRename)
    FocusRingDropdownMenuItem(text = { Text("Delete") }, onClick = onDelete)
  }
}

/** What went wrong reaching a directory - a shared workspace can lose one under the user. */
@Composable
private fun ExplorerError(message: String?) {
  if (message == null) return
  Text(
    text = message,
    style = MaterialTheme.typography.bodyMedium,
    color = MaterialTheme.colorScheme.error,
    modifier = Modifier.fillMaxWidth().padding(horizontal = Spacing.lg, vertical = Spacing.sm),
  )
}

/**
 * How often the listing is re-read: `DEFAULT_REFRESH_INTERVAL`, which the reference sets to 10 s
 * (`packages/filebrowser/src/model.ts:26`).
 */
internal val EXPLORER_REFRESH_INTERVAL: Duration = 10.seconds
