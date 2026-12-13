@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.editor

import com.jupydroid.app.data.fake.FakeNotebookRepository
import com.jupydroid.app.domain.model.FileStamp
import com.jupydroid.app.domain.model.Notebook
import com.jupydroid.app.domain.port.NotebookRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import java.io.FileNotFoundException

// The notebook repositories the editor suites script: one that counts the writes the debounce makes,
// one whose save can be held in flight, and one whose directory went while the document was open.

/** Counts writes, so the debounce can be asserted rather than assumed. */
internal class RecordingNotebookRepository(private val delegate: FakeNotebookRepository = FakeNotebookRepository()) :
  NotebookRepository by delegate {
  var saveCount = 0
    private set

  override suspend fun saveNotebook(notebook: Notebook, expected: FileStamp?): FileStamp {
    saveCount++
    return delegate.saveNotebook(notebook, expected)
  }
}

/**
 * A write that holds until released once [holdSaves] arms it - a disk write on a device is
 * `Dispatchers.IO`, so the editor goes on taking operations while one is in flight. Unarmed it
 * writes straight through, so [loadedEditor]'s seed is unaffected.
 *
 * Each write waits on its own deferred rather than one gate, so a test can finish a *newer*
 * write while an older one is still suspended - the order two real disk writes can complete in.
 */
internal class SlowToSaveNotebookRepository(private val delegate: FakeNotebookRepository = FakeNotebookRepository()) :
  NotebookRepository by delegate {
  private var holding = false
  private val held = ArrayDeque<CompletableDeferred<Unit>>()

  /** Every write that reached the delegate, in completion order - a cancelled one never arrives. */
  val completedWrites = mutableListOf<Notebook>()

  override suspend fun saveNotebook(notebook: Notebook, expected: FileStamp?): FileStamp {
    if (holding) CompletableDeferred<Unit>().also { held.addLast(it) }.await()
    return delegate.saveNotebook(notebook, expected).also { completedWrites += notebook }
  }

  /** From here every write suspends in arrival order until its release. */
  fun holdSaves() {
    holding = true
  }

  /** Lets the most recently arrived write finish; a no-op while none is waiting. */
  fun releaseNewest() {
    held.removeLastOrNull()?.complete(Unit)
  }

  /** Whether a write is waiting on a release - the loop a drain runs on. */
  val writeIsHeld: Boolean
    get() = held.isNotEmpty()
}

/** Reads like the tree it was, refuses every write - the directory went while this was open. */
internal class VanishedNotebookRepository(private val stillReadable: NotebookRepository = FakeNotebookRepository()) :
  NotebookRepository by stillReadable {
  override suspend fun saveNotebook(notebook: Notebook, expected: FileStamp?): FileStamp =
    throw FileNotFoundException("${notebook.id}: open failed: ENOENT (No such file or directory)")
}
