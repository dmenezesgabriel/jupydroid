package com.jupydroid.app.ui.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.jupydroid.app.DocumentOpening
import com.jupydroid.app.OpenDocuments
import com.jupydroid.app.di.EnteredSpacePorts
import com.jupydroid.app.domain.model.EditorSettings
import com.jupydroid.app.domain.model.NotebookBreakpoints
import com.jupydroid.app.domain.model.notebookLeafOf
import com.jupydroid.app.domain.port.formattingOptions
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The document half of the editor: what the notebook *is*, where it lives, and when it is written.
 *
 * Two collaborators live next door and are reached through this, each split off on detekt's
 * `TooManyFunctions` and each time detekt was right: [NotebookKernel] via [kernel] is what the
 * notebook asks its kernel, and [NotebookCellEdits] via [edits] is what it does to its own cells.
 * All three share only the state flow - running a cell has nothing to say about renaming a file,
 * and neither has anything to say about loading one.
 *
 * Typing stays here, in [editCell], and that is not an oversight: text has its own history in
 * Compose's `TextFieldState`, exactly as the reference keeps `notebook:undo` on the editor and
 * `notebook:undo-cell-action` on the document. See [CellUndo].
 */
class EditorViewModel(
  /** The notebook this editor opened - where it lives from then on is [liveNotebookId]. */
  notebookId: String,
  /** The entered Space's workspace and execution ports, owned by `EnteredSpacePorts`. */
  private val ports: EnteredSpacePorts,
  /** The app-lifetime collaborators `AppContainer` holds, grouped in [EditorAppEnvironment]. */
  private val app: EditorAppEnvironment,
  /**
   * Where this notebook says it is open, so a workspace replace edits its cells rather than
   * rewriting the file underneath it (`bulkTextEdits.ts:227`).
   *
   * Defaulted for the same reason [com.jupydroid.app.ui.fileeditor.FileEditorViewModel]'s is: the
   * cases that drive an editor alone are not made to care, and a registry nobody reads costs
   * nothing.
   */
  private val openDocuments: OpenDocuments = OpenDocuments(),
  /** Where a detached run is handed - see [NotebookExecutions]; the app passes the activity-retained one. */
  private val notebookExecutions: NotebookExecutions = NotebookExecutions(),
  /** Which of [notebookId]'s opens this editor is - its tab's key says; see [DocumentOpening]. */
  opening: Int = 0,
) : ViewModel() {
  /**
   * The tree the notebook sits in, for two things and neither of them this notebook's own bytes -
   * those go through [notebookRepository].
   *
   * **To hear where the file went.** A rename can come from the file browser sitting beside the
   * document on a tablet, and the reference's open document learns of it from the contents layer
   * rather than from that browser (`Context._onFileChanged`, `docregistry/src/context.ts:93`).
   *
   * **And to put an export beside it**, which is a file the notebook is not - see
   * [NotebookExport].
   */
  private val workspaceRepository get() = ports.workspaceRepository
  private val notebookRepository get() = ports.notebookRepository
  private val workspaceWatcher get() = ports.workspaceWatcher
  private val workspaceFiles get() = ports.workspaceFiles
  private val kernelGateway get() = ports.kernelGateway
  private val notebookExporter get() = ports.notebookExporter

  /** DAP over the notebook's kernel session - the handshake [debugger] sends; see [NotebookDebugger]. */
  private val kernelDebugger get() = ports.kernelDebugger

  /**
   * Where "the session ended elsewhere" is heard - the Running panel's shutdown lands this
   * notebook on No Kernel through it, the way `session.disposed` does in the reference.
   */
  private val kernelSessions get() = ports.kernelSessions

  /**
   * The Space's kernelspec catalogue - what the saved `kernelspec.name` is resolved through
   * before a kernel is asked for, the way `specsManager.specs` feeds `getDefaultKernel`
   * (`sessioncontext.tsx:1927`).
   */
  private val kernelSpecs get() = ports.kernelSpecs

  /**
   * The entered Space - whose server runs [kernel] and whose catalogue the saved `kernelspec.name`
   * resolves against.
   */
  private val space get() = ports.space

  /**
   * Outlives this ViewModel, because [onCleared] runs *after* `viewModelScope` has been
   * cancelled - `ViewModel.clear()` closes the closeables and only then calls `onCleared`
   * (`ViewModel.jvm.kt:66-68`). Work launched on `viewModelScope` there would never run.
   */
  private val applicationScope get() = app.applicationScope

  /** Only written to, and only by [kernel]: it is the app's count of runs in flight. */
  private val activeCellRuns get() = app.activeCellRuns

  /**
   * Where a breakpoint outlives this ViewModel - see [NotebookBreakpoints]'s own doc for why
   * [debugger] cannot hold that state itself.
   */
  private val notebookBreakpoints get() = app.notebookBreakpoints

  /**
   * The `autosave`/`autosaveInterval` pair the save machinery reads.
   * `internal` rather than `private` so `notebookKey` can stay a file-level extension, for
   * `NotebookCellEdits.uiState`'s reason: a chord dispatch is still a document act, which
   * keeps this file its home - `viewmenu:line-numbering` writes through here.
   */
  internal val editorSettings get() = app.editorSettings

  /**
   * The Space's language server, asked for completions before the kernel.
   */
  private val languageServer get() = app.languageServer

  /**
   * What a PyPI package publishes, so a `%pip` miss pip cannot explain is explained from the
   * source of truth - see [PipInstallExplanation].
   */
  private val wheelIndex get() = app.wheelIndex

  /**
   * How many notebooks on [space] have the language server open - the count that ends its process
   * when the last one closes.
   */
  private val languageServerClients get() = app.languageServerClients
  private val executionKey = NotebookExecutionKey(space.id, DocumentOpening(notebookId, opening))
  private val retainedExecution = notebookExecutions.adopt(executionKey)
  private val _uiState = retainedExecution?.uiState ?: MutableStateFlow(EditorUiState())
  val uiState = _uiState.asStateFlow()

  /**
   * What a save is made from - the notebook, its stamp, the write lock and the gone flag. Up
   * here beside [_uiState] for the reason the members it replaces were: `init` and the
   * collaborators below assign and read it, and a property declared below `init` is reset by
   * its own initialiser afterwards.
   */
  private val persistence = NotebookPersistence(notebookRepository, _uiState)

  /**
   * The settings the save machinery consults, as a `StateFlow` because the answers it needs are
   * synchronous: `schedule()` gates at call time, and the run-end `checkpoint` lambda picks its
   * branch on the current value.
   */
  // `internal` for the same reason as [editorSettings]: `notebookKey`'s history recall reads
  // `accessKernelHistory` and its line-numbering toggle the value it flips.
  internal val settings = editorSettings.observeSettings()
    .stateIn(viewModelScope, SharingStarted.Eagerly, EditorSettings())

  private val save = DocumentAutosave(viewModelScope, settings, { _uiState.value.dirty }) { persistence.persist() }

  private val kernelBindings =
    NotebookKernelBindings(
      checkpoint = {
        // `context.save()` when autosave is on, model-dirty when it is not: a run's outputs are a
        // document change like any edit, so a notebook that ran unsaved owes a write. Read off
        // the repository rather than [settings] because a retained run's checkpoint lands after
        // `viewModelScope` - and the StateFlow it feeds - is gone.
        when (editorSettings.observeSettings().first().autosaveEnabled) {
          true -> persistence.persist()
          false -> _uiState.update { it.copy(dirty = true) }
        }
      },
      onKernelBound = { bound, spec ->
        // `kernelChanged` -> `_updateSpec` (`panel.ts:207,248-258`): a bound kernel is persisted
        // as `metadata.kernelspec` - dirty, then the autosave writes it like any other edit.
        persistence.kernelBound(bound.kernelName, spec)
        _uiState.update { it.copy(dirty = true) }
        save.schedule()
      },
      // Same live read as the checkpoint's: the drain that asks this can be the retained run's,
      // long after this screen's settings StateFlow stopped collecting.
      shutdownOnClose = { editorSettings.observeSettings().first().shutdownKernelOnClose },
      formattingOptions = { settings.value.indentUnit.formattingOptions() },
      // A chord's insert is a document edit like a typed one - same debounced write.
      noteEdited = save::schedule,
    )

  /**
   * Breakpoints in the gutter, and where the kernel stops once a run arms one. Driven straight
   * from the screen; see [NotebookDebugger]. Built before [kernel] since [NotebookCellRuns] arms
   * a cell's breakpoints before it runs - and taken from the retained run when there is one, so
   * the stopped session a detached debugger was watching is still the one step resumes.
   */
  val debugger = retainedExecution?.debugger ?: NotebookDebugger(_uiState, notebookBreakpoints, kernelDebugger)

  /** Run, interrupt and complete. Driven straight from the screen; see [NotebookKernel]. */
  val kernel =
    retainedExecution?.kernel
      ?: NotebookKernel(
        NotebookKernelRuntime(
          uiState = _uiState,
          // `applicationScope`, not `viewModelScope`: a run's collection must outlive this screen -
          // what ends it is `kernel.close`, which the screen's own teardown calls.
          scope = applicationScope,
          activeCellRuns = activeCellRuns,
          bindings = kernelBindings,
          debugger = debugger,
        ),
        NotebookKernelServices(
          kernelGateway = kernelGateway,
          space = space,
          kernelSpecs = kernelSpecs,
          kernelSessions = kernelSessions,
          languageServer = languageServer,
          explanation = PipInstallExplanation(wheelIndex),
        ),
      )

  /** The cell menu and its undo history. Driven straight from the screen; see [NotebookCellEdits]. */
  val edits = NotebookCellEdits(_uiState, save)

  /** Which cells the menu means. Nothing here is written, so it takes no save; see [NotebookCellSelection]. */
  val selection = NotebookCellSelection(_uiState)

  /** The find bar. Writes only when a match is reached out of hiding; see [NotebookSearch]. */
  val search = NotebookSearch(_uiState, save)

  /** The other half of that bar - the only part of searching that rewrites cells. See [NotebookReplace]. */
  val replace = NotebookReplace(_uiState, save)

  /**
   * The notebook this editor is on - **mutable**, because the id is the file's name and a rename
   * moves the file.
   *
   * This is JupyterLab's `Context._path`, which `_updatePath` reassigns in place while the open
   * widget carries on (`packages/docregistry/src/context.ts`). Keeping it here rather than in the
   * navigation key is what lets a rename leave the editor's cells, outputs and execution state
   * alone; re-creating the screen instead would throw away everything that is not on disk.
   *
   * **Snapshot state, because the tab strip reads it in composition** through [document]'s path:
   * `_updatePath` emits `pathChanged` and `title.label` follows it
   * (`packages/docregistry/src/default.ts`). A plain `var` left a tab beneath a terminal on the
   * name it was renamed from, with nothing on screen to redraw it (`RenamedTabBeneathTest`).
   */
  private var liveNotebookId: String by mutableStateOf(notebookId)

  /**
   * This notebook as something a **workspace** replace can edit by path; see [NotebookDocument].
   *
   * Registered from here rather than by itself, because the lifetime is this ViewModel's.
   */
  val document =
    NotebookDocument(
      NotebookDocumentContext(
        scope = viewModelScope,
        uiState = _uiState,
        save = save,
        notebookId = { liveNotebookId },
        reread = { conflict.revert() },
        openedAs = executionKey.opening,
      ),
      repository = notebookRepository,
      saved = { persistence.held() },
    )

  /**
   * `notebook:export-to-format`. Writes a file *beside* the notebook rather than to it, so it
   * takes the workspace and not the save; see [NotebookExport].
   */
  val export = NotebookExport(
    uiState = _uiState,
    exporter = notebookExporter,
    workspace = workspaceRepository,
    scope = viewModelScope,
    // Asked for rather than captured: a rename moves the file while this object lives on.
    notebookId = { liveNotebookId },
    persist = { persistence.persist() },
  )

  init {
    // Before the first ask: the server is shared by every notebook on the Space, so this screen
    // has to be counted from the moment it exists - see [onCleared]'s release.
    languageServerClients.opened(space.id)
    kernel.adopt(kernelBindings)
    // The screen that closed stopped the marks' watch, so a screen that takes its run over starts
    // it again. A fresh kernel started one already; only the adopted one needs this.
    if (retainedExecution != null) {
      val marks = kernel.diagnostics
      marks.start()
    }
    // Open before it has loaded, so a replace can never slip in between the read and the register
    // and rewrite a file this editor is about to overwrite from stale memory. Until the cells are
    // here [sourceOf] answers null, which the engine reads as the conflict it is.
    openDocuments.opened(document)
    viewModelScope.launch {
      _uiState.value =
        try {
          val read = notebookRepository.readStampedNotebook(liveNotebookId)
          persistence.adopt(read)
          val fresh = read.notebook.toEditorUiState(defaultCellId = newCellId())
          retainedExecution?.uiState?.value?.let { fresh.withRetainedRunFrom(it) } ?: fresh
        } catch (e: IllegalArgumentException) {
          EditorUiState(error = e.message)
        }
      if (retainedExecution == null) seedKernelPreference()
      debugger.seed(_uiState.value.cells)
      if (_uiState.value.dirty) save.schedule()
    }
    // The rename that did not come from this screen - from the browser beside it, or from a folder
    // above it. `Context._onFileChanged` -> `_updatePath`, and without it the next debounced save
    // writes the old path back into existence.
    DocumentFileFollow(workspaceFiles.changes, workspaceWatcher, { liveNotebookId }, ::adopt, ::stopWriting) {
      conflict.followDisk(it)
    }.followIn(viewModelScope)
  }

  /**
   * The file is gone, so nothing more goes to it. `SaveHandler.dispose()` clears its timer and
   * writes nothing; ours has to say so, because `onCleared` *does* write and a farewell flush after
   * a delete puts the notebook back.
   */
  private fun stopWriting() {
    persistence.markGone()
    save.discard()
    _uiState.update { it.copy(gone = true) }
  }

  /**
   * `Context._populate`'s second half (`docregistry/src/context.ts:587-603`): the saved
   * `kernelspec.name`/`language_info.name` become the session's `kernelPreference`, resolved
   * through the Space's catalogue before it ever reaches a connect. When it resolves to
   * nothing - a kernelspec uninstalled since the file was written - the reference opens
   * `selectKernel` right here; the owe is what [EditorUiState.kernelPickRequired] counts.
   */
  private suspend fun seedKernelPreference() {
    val preference = persistence.held()?.kernelPreference ?: return
    kernel.kernelPreference = preference
    if (kernelSpecs.specs(space).preferredKernelName(preference) != null) return
    _uiState.update { it.copy(kernelPickRequired = it.kernelPickRequired + 1) }
  }

  /**
   * Takes an edit from the cell's editor. Saving is debounced because a write per keystroke
   * would rewrite the file on every character; [onCleared] is the escape hatch for when the
   * screen is going away and the debounce will not get its chance.
   */
  fun editCell(cellId: String, source: String) {
    // A report of the source already held is no edit: the field reports once more as it leaves
    // the screen (`reportCellEdits`), and after a save that would mark the saved notebook dirty.
    if (_uiState.value.cells.any { it.id == cellId && it.source == source }) return
    // `onTextChange` -> `reset()` (`packages/notebook/src/history.ts:313-319`): typing ends a walk
    // through the kernel's history, so the next tap starts one against the cell as it is now. It
    // ignores the edit the walk itself caused, which is why it is told the source rather than that
    // *an* edit happened.
    kernel.history.sourceReported(source)
    // Re-found after the edit, not before: *"startQuery is also used as 'restartQuery' after each
    // text change"* (`packages/notebook/src/searchprovider.ts:391-395`). A no-op while the find
    // bar is closed, which is almost always.
    _uiState.update { it.withSource(cellId, source).withSearchRecomputed() }
    save.schedule()
  }

  /**
   * A rendered markdown cell was tapped, so it shows its source - `showEditor()`.
   *
   * Here rather than in the cell because a *run* has to be able to close it again, and a flag only
   * the composable could see left an open editor open through a Run All. See [MarkdownEditing].
   */
  fun markdownEditRequested(cellId: String) {
    _uiState.update { it.withMarkdownEditorOpened(cellId) }
  }

  /**
   * Takes on the id the repository moved the file to.
   *
   * Reached only through `WorkspaceChange.Renamed`: renames ask the workspace layer - the tab
   * strip's `docmanager:rename` equivalent and the browser's row alike - so they arrive here as
   * change events, `Context._onFileChanged` style, and never through a method on this screen.
   *
   * `Context._updatePath`: the document did not change, only where it lives - so the id is
   * reassigned in place and everything the editor holds carries on.
   */
  private fun adopt(moved: String) {
    liveNotebookId = moved
    persistence.movedTo(moved)
    // The id is the path and the bar shows the name: `PathExt.basename(sender.localPath)`
    // (`packages/docregistry/src/default.ts:618-621`).
    _uiState.update { it.copy(title = notebookLeafOf(moved), notebookId = moved) }
    kernel.sessionRename.follow(moved)
  }

  /**
   * `docmanager:save`, run on the way out - the screen's close gate and the tab strip's both.
   * Delegated to [document] so the two callers share the one flush-and-check rather than keeping
   * a copy each.
   */
  fun saveNow(onSaved: () -> Unit) = document.saveNow(onSaved)

  /**
   * The close dialog's Discard: owed work is dropped - `SaveHandler.dispose()` clears its timer
   * and writes nothing, so the close that follows must not flush it back.
   */
  fun discardChanges() = document.discardChanges()

  public override fun onCleared() {
    openDocuments.closed(document)
    val hadUnsavedWork = save.cancelPending()
    // The marks are this screen's, and the sync that feeds them is what starts the Space's server
    // lazily - left armed on the kernel's scope it would start a fresh one after the stop below
    // and keep it past the retained run's drain (ADR-0199). Before the stop, so nothing can sync
    // in between.
    val marks = kernel.diagnostics
    marks.stop()
    applicationScope.launch {
      if (!save.discarded && (hadUnsavedWork || _uiState.value.dirty)) persistence.persist()
      // A run in flight is not the screen's to end - kernel, collectors and this state flow move
      // to the retained executions, which closes them when the last run drains (ADR-0025). The
      // kernel's own count is read beside the state's because a finished cell's checkpoint can
      // still be writing: `runInFlight` is already false there, and closing would take the write.
      when (_uiState.value.runInFlight || kernel.cellRunsInFlight.value > 0) {
        true -> handOffRun()
        false -> kernel.close(applicationScope)
      }
      // The screen was the server's last user in this Space, so its process ends with it. A
      // second open notebook keeps the count above zero and the shared server alive; the Space's
      // own Stop ends it too, for a Space no notebook is left on.
      if (languageServerClients.closed(space.id)) languageServer.stop(space)
    }
  }

  /**
   * Hands the detached run to [notebookExecutions] with the file follow the screen kept - a
   * rename or delete announced while the run is gone still has to reach the path its checkpoint
   * writes and the `gone` that stops the write-back. The dead screen's own [adopt]/[stopWriting]
   * do the work: they only ever touched this ViewModel's fields, which the retained bindings
   * keep alive. The job is the holder's to cancel - adoption hands following back to the screen
   * that took the run over, and the drain leaves nothing that still cares where the file went.
   */
  private fun handOffRun() {
    val follow = DocumentFileFollow(workspaceFiles.changes, null, { liveNotebookId }, ::adopt, ::stopWriting)
    notebookExecutions.retain(
      NotebookExecutionHandoff(
        key = executionKey,
        kernel = kernel,
        debugger = debugger,
        uiState = _uiState,
        scope = applicationScope,
        followJob = follow.followChangesIn(applicationScope),
      ),
    )
  }

  /**
   * Focus arrived in or left a cell's editor. What that does to the state - select then edit on
   * the way in, and a stale report ignored on the way out - is [withFocusReported]'s.
   */
  fun cellFocusChanged(cellId: String, focused: Boolean) {
    // A history walk belongs to the cell it started in - see [NotebookHistory.reset], which is a
    // narrowing of the reference rather than a copy of it. Reset on *either* edge: the cell being
    // left is done with its walk, and the cell being entered must not inherit one.
    kernel.history.reset()
    _uiState.update { state -> state.withFocusReported(cellId, focused) }
  }

  /** What to do about a refused save. Driven straight from the screen; see [NotebookSaveConflict]. */
  val conflict = NotebookSaveConflict(
    NotebookSaveConflictContext(
      uiState = _uiState,
      scope = viewModelScope,
      repository = notebookRepository,
      notebookId = { liveNotebookId },
      writes = persistence.writes,
    ),
    saveOver = { persistence.persist(overwriting = true) },
    dropOwedWrite = { save.cancelPending() },
    adopt = { read -> persistence.adopt(read) },
    held = { persistence.heldStamp() },
  )
}
