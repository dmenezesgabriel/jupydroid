package com.jupydroid.app.ui.explorer

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jupydroid.app.domain.model.Space
import com.jupydroid.app.domain.model.WorkspaceEntry
import com.jupydroid.app.domain.model.WorkspaceEntryKind
import com.jupydroid.app.domain.model.untitledNotebookIn
import com.jupydroid.app.domain.port.KernelSpecs
import com.jupydroid.app.domain.port.NotebookRepository
import com.jupydroid.app.domain.port.WorkspaceFiles
import com.jupydroid.app.domain.port.WorkspaceRepository
import com.jupydroid.app.ui.ROOT_LABEL
import com.jupydroid.app.ui.crumbsFor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Browsing the workspace one directory at a time.
 *
 * A single pane that replaces its contents as you descend, with a breadcrumb above it - which is
 * what JupyterLab's file browser is (`BreadCrumbs` + `DirListing`), and what a phone wants anyway:
 * a tree's indentation would spend the width the names need.
 *
 * It opens on the root every launch rather than resuming where it left off - the reference
 * persists the cwd in the state DB (`FileBrowserModel.restore`,
 * `packages/filebrowser/src/model.ts:369`). Recents is this app's resume surface, so a restored
 * directory would re-ask a question it already answers.
 *
 * ```
 * ExplorerViewModel(workspaceRepository, workspaceFiles, notebookRepository, kernelSpecs, space).open(entry)
 * ```
 */
class ExplorerViewModel(
  private val workspaceRepository: WorkspaceRepository,
  /** What the browser's New, Rename and Delete act through - the listing itself is [workspaceRepository]'s. */
  private val workspaceFiles: WorkspaceFiles,
  /**
   * For the one type the workspace cannot make on its own: a notebook is nbformat, not an empty
   * file with an `.ipynb` name. `new_untitled` gives `type: "notebook"` its own branch and the
   * server writes content into it (`services/contents/manager.py:605-607`).
   */
  private val notebookRepository: NotebookRepository,
  /** Asked for [space]'s default kernel, the one a new notebook records - see [create]. */
  private val kernelSpecs: KernelSpecs,
  /** The entered Space, whose default kernel a new notebook records. */
  private val space: Space,
  private val rootLabel: String = ROOT_LABEL,
) : ViewModel() {
  private val _uiState = MutableStateFlow(ExplorerUiState())
  val uiState: StateFlow<ExplorerUiState> = _uiState.asStateFlow()

  /**
   * What a pending overwrite would move, since the answer arrives long after the question.
   *
   * The state carries the *name* because that is what the dialog says; the path it would move is
   * bookkeeping, and putting it on screen state would be putting it somewhere it is never read.
   */
  private var renamingPath: String? = null

  /**
   * Which directory is being listed, which leads [ExplorerUiState.path] while a listing is in
   * flight - see [goTo]. The screen shows where we *are*; this is where we are going.
   */
  private var browsing: String = ""

  /** The listing in flight, so the next one can cancel it - see [goTo]. */
  private var listing: Job? = null

  init {
    goTo("")
  }

  /**
   * Descends into a directory, or hands a file to [onOpenFile].
   *
   * The explorer does not decide what opens a file - a notebook and a `.py` are different
   * documents with different editors, as they are in the reference, where the browser asks the
   * document manager to open a path and the factory is chosen from it.
   *
   * One tap does it, which is `singleClickNavigation`'s on-state worn permanently - the reference
   * defaults it off so a click selects and a double-click opens
   * (`packages/filebrowser-extension/schema/browser.json`). A touch screen has no click that
   * selects to spend, so picking a row is the long press and the row's other acts ride it.
   */
  fun open(entry: WorkspaceEntry, onOpenFile: (WorkspaceEntry) -> Unit = {}) {
    if (entry.kind != WorkspaceEntryKind.DIRECTORY) return onOpenFile(entry)
    goTo(entry.path)
  }

  /**
   * Lists [path] and shows it, or reports why it could not.
   *
   * A directory can vanish under the explorer - the workspace is shared with the kernel, and a
   * cell can remove the folder being looked at - so a failure leaves the view where it was and
   * says so, rather than emptying the screen or throwing.
   *
   * @param justCreated what a creation just made, so the screen can scroll to it - carried *into*
   *   the listing rather than set after it. This launches its own coroutine, so setting it
   *   afterwards raced the listing and lost: the fresh state built here overwrote it, audit A3's
   *   row stayed below the fold, and every unit test stayed green. The flow is what caught it.
   */
  fun goTo(path: String, justCreated: String? = null) {
    // **The latest navigation wins, and the poll follows it rather than fighting it.** Two
    // listings used to be able to be in flight at once - `refresh` re-listing what was on screen
    // while a `goTo` was on its way somewhere else - and whichever finished last wrote the state.
    // Cancelling settles the order, and [browsing] is what stops a poll launched in between from
    // re-listing the directory we are leaving. Found on the tablet, where the breadcrumb is
    // the first thing that navigates this browser from outside it;
    // `aListingAlreadyInFlightDoesNotOverwriteWhereWeJustWent`
    // is the pin.
    browsing = path
    listing?.cancel()
    listing = viewModelScope.launch {
      val listed = runCatching { workspaceRepository.list(path) }
      listed.onSuccess { entries ->
        // `nameTaken` is carried rather than rebuilt fresh: it is an unanswered question, not
        // stale state - the poll ticks while the dialog is up, and a landing listing must not
        // retract an ask nobody answered (`aPollDoesNotRetractTheOverwriteQuestion`). Nothing
        // else can drop it while it is up, because the dialog is modal.
        _uiState.value = listingOf(path, entries, rootLabel, justCreated, _uiState.value.nameTaken)
      }
      listed.onFailure { failure -> _uiState.reportListingFailure(path, failure) }
    }
  }

  /**
   * Creates one [NewItem] in the directory being browsed.
   *
   * **One typed call, not one method per menu item** - which is the reference's own shape:
   * `_createNew` takes `{path, type}` and the server's `new_untitled` branches on the type
   * (`packages/filebrowser/src/browser.ts:529-566`, `services/contents/manager.py:599-614`).
   * Three methods here were three spellings of one act, and detekt counting them was right.
   *
   * The *directory being browsed*, because that is what `_createNew` passes - `path:
   * this.model.path`. Every name is the server's, never ours: `untitled.py`, `Untitled Folder`
   * with its counting space, `Untitled.ipynb` written as real nbformat so that opening it is not
   * an error. A notebook goes through the notebook repository rather than
   * `createFile("ipynb")` for that last reason - an empty file with an `.ipynb` name is not one.
   *
   * The notebook records [space]'s default kernel, which is what `createNew` falls back to when no
   * kernel is named (`jupyterlab@7f0e690 packages/notebook-extension/src/index.ts`). The kernel's
   * own name and never the Space: the notebook belongs to the Space by living in its tree, and a
   * Space-qualified name would fail to start anywhere else.
   */
  fun create(item: NewItem) = relistAfter {
    val directory = _uiState.value.path
    when (item) {
      NewItem.PYTHON_FILE -> workspaceFiles.createFile(directory, "py")
      NewItem.FOLDER -> workspaceFiles.createFolder(directory)
      NewItem.NOTEBOOK -> notebookRepository.createNotebook(
        untitledNotebookIn(directory),
        kernelSpecs.specs(space).defaultSpec,
      ).id
    }
  }

  /**
   * Lists the current directory again.
   *
   * The workspace is **shared** - it is the kernel's `HOME` - so what is on screen goes stale
   * without anything here doing wrong: an editor writes the notebook the browser is showing, an
   * import lands a file, a cell writes beside its own notebook. The reference keeps its browser
   * fresh with a poll (`FileBrowserModel`, `DEFAULT_REFRESH_INTERVAL = 10000`,
   * `standby: 'when-hidden'`); ours refreshes when the screen comes back, which is the moment that
   * matters on a phone showing one thing at a time. See "Known residual risks" for the case that
   * leaves open.
   *
   * A6 is why this is not optional: an edit must move the row's time, and the row is here now.
   */
  fun refresh() {
    // [browsing] and not `uiState.path`: where we are *going*, which is the same thing except
    // while a listing is in flight - and that is exactly when this used to undo one.
    goTo(browsing)
  }

  /**
   * Renames [entry] to [name], or asks before replacing something already called that.
   *
   * The reference renames from the row itself and joins the typed name onto the directory being
   * browsed (`PathExt.join(this._model.path, newName)`, `listing.ts:2621`); the repository does
   * that joining, so a name is only ever a name here.
   */
  fun rename(entry: WorkspaceEntry, name: String) = move(entry.path, name) {
    workspaceFiles.rename(entry.path, name)
  }

  /**
   * Answers "already exists, overwrite?" - yes replaces what is there, no leaves both alone.
   *
   * One method taking the answer rather than two named for the outcomes, which is the shape of
   * `shouldOverwrite(path): Promise<boolean>` with `renameFile` acting on the boolean, and the
   * shape `EditorViewModel` already answers this same question in.
   */
  fun answerOverwrite(accepted: Boolean) {
    val taken = _uiState.value.nameTaken ?: return
    val renaming = renamingPath
    // Cleared either way: the question has been answered, and leaving it up would ask it again.
    _uiState.update { it.copy(nameTaken = null) }
    if (accepted && renaming != null) {
      move(renaming, taken) { workspaceFiles.overwrite(renaming, taken) }
    }
  }

  /**
   * Deletes [entry], permanently, and shows what is left.
   *
   * Asked about first - the confirmation belongs to the screen, as `DirListing.delete` puts it in
   * front of `_delete` (`listing.ts:451-500`). A folder with anything in it comes back as an
   * error, because the server sharing this workspace refuses that too.
   */
  fun delete(entry: WorkspaceEntry) = relistAfter {
    workspaceFiles.delete(entry.path)
    // Nothing to bring into view: what it named is gone.
    ""
  }

  /**
   * Runs a change to the directory and shows the result, or reports why it did not happen.
   *
   * Listing again rather than patching the rows: the workspace is shared, so the directory may
   * have changed for other reasons since it was last read, and a re-read is the only honest
   * answer.
   */
  private fun relistAfter(changing: suspend () -> String) {
    viewModelScope.launch {
      val changed = runCatching { changing() }
      // Named so the listing can bring it into view - the reference does the same by other
      // means: `_createNew` hands the result to `rename()`, which selects and scrolls to it.
      // Cleared by the next plain `goTo`, which builds a fresh state, so nothing has to
      // remember to put it down again.
      // `browsing`, like `refresh` reads it: a navigation can be in flight while the act
      // lands, and re-listing the path on screen would cancel it and stand the browser back
      // in the folder just left - `aDeleteFinishedMidNavigationRelistsWhereWeAreGoing`.
      changed.onSuccess { created -> goTo(browsing, justCreated = created) }
      changed.onFailure { failure -> _uiState.reportRelistFailure(failure) }
    }
  }

  /**
   * Moves [from] to [name] and re-lists, or says why it did not happen.
   *
   * The split between the two refusals is the reference's: only a taken name becomes
   * `"%1" already exists, overwrite?`, everything else rethrows (`renameFile`,
   * `docmanager/src/dialogs.ts`). The name comes from the caller rather than out of the
   * exception, the way the tab strip's `TakenTabName` keeps the name it asked for.
   */
  private fun move(from: String, name: String, moving: suspend () -> String) {
    renamingPath = from
    viewModelScope.launch {
      val moved = runCatching { moving() }
      // `browsing`, the same reason [relistAfter] reads it: a rename that lands while a
      // navigation is in flight re-lists where the user is going, not the directory still on
      // screen - `aRenameFinishedMidNavigationRelistsWhereWeAreGoing`.
      moved.onSuccess { goTo(browsing) }
      moved.onFailure { failure -> _uiState.reportFailedMove(failure, name) }
    }
  }
}

/**
 * The whole state a finished listing puts on screen, built from the listing and nothing else.
 *
 * **A fresh state rather than a `copy`**, so nothing stale survives a navigation - an error from
 * the directory we just left, a `justCreated` row that belongs to another folder.
 *
 * At file level, and private, because it needs no part of the ViewModel - everything it reads is
 * an argument. Every `goTo` case in `ExplorerViewModelTest` goes through it.
 *
 * The one exception to fresh: [nameTaken] is handed in from the state being replaced, because it
 * is an unanswered question rather than anything a navigation could stale - the poll ticks while
 * the dialog is up, and the ask survives until its answer (`aPollDoesNotRetractTheOverwriteQuestion`).
 *
 * ```
 * _uiState.value = listingOf(path, entries, rootLabel, justCreated = null, nameTaken = null)
 * ```
 */
private fun listingOf(
  path: String,
  entries: List<WorkspaceEntry>,
  rootLabel: String,
  justCreated: String?,
  nameTaken: String?,
): ExplorerUiState = ExplorerUiState(
  path = path,
  entries = entries,
  crumbs = crumbsFor(path, rootLabel),
  error = null,
  nameTaken = nameTaken,
  justCreated = justCreated,
)

/**
 * **A cancellation is not a failure to report, and `runCatching` cannot tell them apart.** The
 * `cancel()` in [ExplorerViewModel.goTo] is the ViewModel's own doing - the newer navigation
 * winning - so the browser drew *"StandaloneCoroutine was cancelled"* in `colorScheme.error` over a
 * listing that was perfectly correct. Late, too, which is why it was visible rather than transient:
 * `DiskWorkspaceRepository.list` is a `withContext(ioDispatcher)` (`:39`), which raises the
 * cancellation when its block *finishes* - by then the newer listing has written a clean state and
 * this `copy` puts the banner back on top of it. Found by looking at a frame the flow that captured
 * it had reported green.
 */
private fun MutableStateFlow<ExplorerUiState>.reportListingFailure(path: String, failure: Throwable) {
  if (failure is CancellationException) throw failure
  update { it.copy(error = failure.message ?: "could not open '$path'") }
}

/** A creation, rename or delete that landed re-lists, so only its refusal reaches the screen. */
private fun MutableStateFlow<ExplorerUiState>.reportRelistFailure(failure: Throwable) {
  update { it.copy(error = failure.message) }
}

/** A rename's refusal keeps [name] when it was the name that was taken - see [afterFailedMove]. */
private fun MutableStateFlow<ExplorerUiState>.reportFailedMove(failure: Throwable, name: String) {
  update { it.afterFailedMove(failure, name) }
}
