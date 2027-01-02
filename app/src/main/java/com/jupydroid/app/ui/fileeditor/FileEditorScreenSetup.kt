package com.jupydroid.app.ui.fileeditor

import androidx.compose.runtime.Immutable
import com.jupydroid.app.OpenDocuments
import com.jupydroid.app.data.fake.FakeWorkspaceFiles
import com.jupydroid.app.data.fake.FakeWorkspaceWatcher
import com.jupydroid.app.di.EnteredWorkspacePorts
import com.jupydroid.app.domain.model.MatchedLine
import com.jupydroid.app.domain.port.EditorSettingsRepository
import com.jupydroid.app.domain.port.WorkspaceFiles
import com.jupydroid.app.domain.port.WorkspaceRepository
import com.jupydroid.app.domain.port.WorkspaceWatcher
import kotlinx.coroutines.CoroutineScope

/**
 * What one plain-file entry is built from: the file it opens, the eight ports its
 * [FileEditorViewModel] is made of, and the search result it was opened to land on - as one value.
 *
 * [FileEditorScreen] was told fifteen of these beside four acts, a modifier and its view model. It is
 * a *dependency set* rather than a reading of one subject, so it travels as one value the destination
 * that owns those collaborators builds, exactly as the notebook entry's does (ADR-0241).
 *
 * **Eight of its members are exactly [FileEditorViewModel]'s constructor**, which is what
 * [fileEditorViewModel] builds from them - the mapping is hidden here rather than repeated at the
 * call site, where the same port would otherwise be named once for the screen and once for the view
 * model. The ninth, [reveal], is what the screen's own effect lands on and the view model never sees.
 *
 * **Values only, and two screens built from the same entry compare equal.** Every field a caller
 * supplies the same reference for compares structurally, and `FileEditorDestination` supplies all
 * nine. A field left at its default is a fresh instance at each construction - which is harmless for
 * the three below, since only the first one is ever read: they feed the `viewModel { }` that
 * composition remembers, exactly as `EditorScreenSetup`'s do (ADR-0246).
 *
 * ```
 * FileEditorScreen(setup = FileEditorScreenSetup(path = "reports/data.csv", …), asks = …)
 * ```
 */
@Immutable
data class FileEditorScreenSetup(
  /** The file this entry opens - where it lives from then on is the view model's `livePath`. */
  val path: String,
  val workspaceRepository: WorkspaceRepository,
  val applicationScope: CoroutineScope,
  /**
   * `fileeditor:toggle-autoclosing-brackets-universal` - the same setting the notebook's cells
   * read, and the toggle for it lives on the notebook's View menu since this screen has no top
   * bar of its own to put a second one on.
   */
  val editorSettingsRepository: EditorSettingsRepository,
  /** Hears the file written by anything else. Defaulted for a test that drives this screen alone. */
  val workspaceWatcher: WorkspaceWatcher = FakeWorkspaceWatcher(),
  /** Announces a rename or delete made in the browser beside this file. Defaulted as [workspaceWatcher] is. */
  val workspaceFiles: WorkspaceFiles = FakeWorkspaceFiles(),
  /**
   * Where this document says it is open, so a workspace replace edits the model rather than the
   * file. Defaulted so a test driving this screen alone need not supply one.
   */
  val openDocuments: OpenDocuments = OpenDocuments(),
  /** Which of [path]'s opens this screen's tab is - see `DocumentOpening`. */
  val opening: Int = 0,
  /**
   * A search result this screen was opened from, to be landed on - `IEditorOptions.selection`,
   * which `searchView.open` builds from the match's own range (`searchView.ts:2240-2256`).
   *
   * Null for every other way of opening a file, which is every way but a search result.
   */
  val reveal: MatchedLine? = null,
) {
  /**
   * The screen's view model, built from the eight members that are its constructor.
   *
   * ```
   * val viewModel: FileEditorViewModel = viewModel { setup.fileEditorViewModel() }
   * ```
   */
  internal fun fileEditorViewModel(): FileEditorViewModel = FileEditorViewModel(
    filePath = path,
    workspace = EnteredWorkspacePorts(
      workspaceRepository = workspaceRepository,
      workspaceFiles = workspaceFiles,
      workspaceWatcher = workspaceWatcher,
    ),
    applicationScope = applicationScope,
    openDocuments = openDocuments,
    editorSettings = editorSettingsRepository,
    opening = opening,
  )
}
