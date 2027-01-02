package com.jupydroid.app.di

import com.jupydroid.app.data.fake.FakeDocumentCheckpoints
import com.jupydroid.app.data.fake.FakeDocumentSharer
import com.jupydroid.app.data.fake.FakeNotebookRepository
import com.jupydroid.app.data.fake.FakeRecentDocumentsRepository
import com.jupydroid.app.data.fake.FakeWorkspaceFiles
import com.jupydroid.app.data.fake.FakeWorkspaceRepository
import com.jupydroid.app.data.fake.FakeWorkspaceSearcher
import com.jupydroid.app.data.fake.FakeWorkspaceWatcher
import com.jupydroid.app.domain.port.DocumentCheckpoints
import com.jupydroid.app.domain.port.DocumentSharer
import com.jupydroid.app.domain.port.NotebookRepository
import com.jupydroid.app.domain.port.RecentDocumentsRepository
import com.jupydroid.app.domain.port.WorkspaceFiles
import com.jupydroid.app.domain.port.WorkspaceRepository
import com.jupydroid.app.domain.port.WorkspaceSearcher
import com.jupydroid.app.domain.port.WorkspaceWatcher

/**
 * The ports one entered Space binds to its own workspace tree.
 *
 * They live for the Space's entry, built once in [AppContainer.portsOf], and read, write or watch
 * the same directory - a tree on disk needs no running Space.
 */
data class EnteredWorkspacePorts(
  val notebookRepository: NotebookRepository = FakeNotebookRepository(),
  /**
   * The same tree [notebookRepository] writes into, read as files rather than as notebooks - the
   * explorer shows the folders and the data files a notebook puts there, which a list of
   * notebooks cannot.
   */
  val workspaceRepository: WorkspaceRepository = FakeWorkspaceRepository(),
  /**
   * The same tree, acted on rather than read: what creates, renames and deletes its files, and the
   * `changes` those acts announce to whatever is open on them.
   */
  val workspaceFiles: WorkspaceFiles = FakeWorkspaceFiles(),
  /**
   * The same tree again, asked which files hold something rather than what is at a path - a
   * different question with a different shape, so a port of its own.
   */
  val workspaceSearcher: WorkspaceSearcher = FakeWorkspaceSearcher(),
  /**
   * The same tree again, heard rather than read: what the kernel, a shell or a second client wrote,
   * which [workspaceFiles]' `changes` - this app's own moves - cannot report.
   */
  val workspaceWatcher: WorkspaceWatcher = FakeWorkspaceWatcher(),
  /**
   * The same tree again, as what each file was: the one point it can be put back to, which no
   * read of the tree as it is now can answer.
   */
  val documentCheckpoints: DocumentCheckpoints = FakeDocumentCheckpoints(workspaceRepository),
  /**
   * What was opened, which no listing of the tree can answer - a recent is a record of an act.
   * Kept apart from [notebookRepository] for that reason, and because it remembers plain files
   * and folders too.
   */
  val recentDocuments: RecentDocumentsRepository = FakeRecentDocumentsRepository(),
  /**
   * How an exported file leaves the app, which the reference has no equivalent of - it exports by
   * browser download. See [DocumentSharer].
   */
  val documentSharer: DocumentSharer = FakeDocumentSharer(),
)
