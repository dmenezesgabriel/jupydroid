package com.jupydroid.app.ui.fileeditor

import com.jupydroid.app.OpenDocuments
import com.jupydroid.app.data.fake.FakeEditorSettingsRepository
import com.jupydroid.app.data.fake.FakeWorkspaceFiles
import com.jupydroid.app.data.fake.FakeWorkspaceRepository
import com.jupydroid.app.data.fake.FakeWorkspaceWatcher
import com.jupydroid.app.domain.model.MatchedLine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What one plain-file entry is built from is one value when the same entry is wired twice.
 *
 * [FileEditorScreen] was told fifteen things, and nine of them are its dependency set: the file it
 * opens, the eight ports its `FileEditorViewModel` is made of, and the search result it was opened
 * to land on. They travel as [FileEditorScreenSetup], and the screen's acts as
 * [FileEditorScreenAsks], because the two change for different reasons - a new port does not arrive
 * with a new act (ADR-0239, ADR-0241).
 *
 * ```
 * FileEditorScreen(setup = FileEditorScreenSetup(path = "notes.py", …), asks = FileEditorScreenAsks(…))
 * ```
 */
class FileEditorScreenSetupTest {
  @Test
  fun theSameDependenciesTwiceAreOneValue() {
    val first = setup()
    val second = setup()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /**
   * The path is what the screen's `FileEditorViewModel` is built from and what its breadcrumb walks,
   * so another file is another entry - a setup that dropped it would hand the second tab the first
   * one's document.
   */
  @Test
  fun anotherFileIsAnotherSetup() {
    assertNotEquals(setup(), setup(path = "other.py"))
  }

  /**
   * Which of the file's opens this tab is rides here rather than in the navigation key, since a
   * recreatable document is opened again under the next ordinal (`DocumentOpening`).
   */
  @Test
  fun anotherOpeningOfTheSameFileIsAnotherSetup() {
    assertNotEquals(setup(), setup(opening = 1))
  }

  /**
   * A search result the entry was opened to land on is the one part of the setup that arrives after
   * the entry is built, and the effect that consumes it is keyed on it.
   */
  @Test
  fun aSearchResultToLandOnIsAnotherSetup() {
    assertNotEquals(setup(), setup(reveal = MatchedLine(line = 1, text = "cat = 1", range = 0..2)))
  }

  /**
   * The nine values one plain-file entry hands its screen, rebuilt from the same references - which
   * is the rule a caller that needs the value to compare equal follows: every field, because a field
   * left at its default is a fresh instance at each construction.
   */
  private fun setup(path: String = "notes.py", opening: Int = 0, reveal: MatchedLine? = null) = FileEditorScreenSetup(
    path = path, workspaceRepository = workspaceRepository,
    applicationScope = scope, workspaceWatcher = workspaceWatcher,
    workspaceFiles = workspaceFiles, editorSettingsRepository = settingsRepository,
    openDocuments = openDocuments, opening = opening, reveal = reveal,
  )

  private val workspaceRepository = FakeWorkspaceRepository()
  private val workspaceWatcher = FakeWorkspaceWatcher()
  private val workspaceFiles = FakeWorkspaceFiles()

  // A scope nothing launches on: the setup carries the screen's scope, and this test runs no work.
  private val scope = CoroutineScope(Job())
  private val settingsRepository = FakeEditorSettingsRepository()
  private val openDocuments = OpenDocuments()
}
