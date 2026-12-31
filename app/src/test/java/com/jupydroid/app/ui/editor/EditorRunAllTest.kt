@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.editor

import com.jupydroid.app.MainDispatcherRule
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Run all: every code cell runs in order, a markdown cell is rendered and not executed, a raw
 * cell is passed over, and the run stops at the first cell that raises.
 */
class EditorRunAllTest {
  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  @Test
  fun runAll_runsEveryCodeCellAndSkipsMarkdown() = runTest {
    val gateway = RecordingKernelGateway()
    val viewModel =
      loadedEditor(EditorSetup(gateway = gateway, cells = listOf(codeCell, markdownCell, secondCodeCell)))

    viewModel.kernel.run(RunRange.ALL)
    advanceUntilIdle()

    assertEquals(listOf("c1", "c3"), gateway.executed)
  }

  /**
   * Jupyter aborts the rest of a queued run once a cell raises, and so must this: carrying on
   * would run later cells against state the failed one never produced.
   */
  /**
   * **A range run renders the markdown cells in it rather than skipping them**, which is what
   * `Private.runCells` does: it is handed every widget and decides per cell what running one means,
   * and for markdown that is `rendered = true` (`packages/notebook/src/cellexecutor.ts`).
   *
   * Ours filtered the queue to code cells and left an open markdown editor open, because
   * rendered-ness lived in the composable rather than in the state. It lives here now.
   */
  @Test
  fun runAll_rendersTheMarkdownCellsItPassesAndExecutesOnlyTheCode() = runTest {
    val gateway = RecordingKernelGateway()
    val viewModel =
      loadedEditor(EditorSetup(gateway = gateway, cells = listOf(codeCell, markdownCell, secondCodeCell)))
    viewModel.markdownEditRequested(markdownCell.id)

    viewModel.kernel.run(RunRange.ALL)
    advanceUntilIdle()

    assertTrue("running a markdown cell renders it", viewModel.uiState.value.isMarkdownRendered(markdownCell.id))
    assertEquals("and never reaches the kernel", listOf("c1", "c3"), gateway.executed)
  }

  /**
   * **A raw cell in a run is passed over entirely** - not queued, not rendered, not failed.
   * `runCell`'s switch answers `markdown` and `code` and falls to `default: break`
   * (`packages/notebook/src/cellexecutor.ts:36-141`), so a run containing one behaves exactly as a
   * run without it and the cell keeps saying `raw`.
   */
  @Test
  fun runAll_passesOverARawCellWithoutQueueingOrFailingIt() = runTest {
    val gateway = RecordingKernelGateway()
    val viewModel =
      loadedEditor(EditorSetup(gateway = gateway, cells = listOf(codeCell, rawCell, secondCodeCell)))

    viewModel.kernel.run(RunRange.ALL)
    advanceUntilIdle()

    assertEquals(listOf("c1", "c3"), gateway.executed)
    assertNull("a raw cell is never even queued", viewModel.uiState.value.executionOf(rawCell.id))
  }

  @Test
  fun runAll_stopsAtTheFirstCellThatRaises() = runTest {
    val gateway = RecordingKernelGateway(raiseOn = "c1")
    val viewModel = loadedEditor(EditorSetup(gateway = gateway, cells = listOf(codeCell, secondCodeCell)))

    viewModel.kernel.run(RunRange.ALL)
    advanceUntilIdle()

    assertEquals(listOf("c1"), gateway.executed)
  }

  // --- Audit A2: a notebook being looked at never has zero cells ---
}
