package com.jupydroid.app.ui.editor

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.domain.port.CompletionResult
import com.jupydroid.app.theme.JupydroidTheme
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What a notebook draws before its file has been read, on the instrumented surface a person's
 * frame reaches: `EditorContent`'s own `loaded` branch, with `EditorUiState`'s default
 * `loaded = false`. The screen must say `Loading…` rather than an empty list or a footer over a
 * document it has not seen - the completeness state the window item's PRD named and no test held.
 */
@RunWith(AndroidJUnit4::class)
class EditorLoadingStateTest {
  @get:Rule val compose = createComposeRule()

  @Test
  fun anUnreadNotebookDrawsLoading() {
    compose.setContent { JupydroidTheme { UnloadedNotebook() } }

    val loading = compose.onNodeWithText("Loading…")
    loading.assertIsDisplayed()
  }

  /** The document's own content with no file behind it: `EditorUiState`'s `loaded` default. */
  @Composable
  private fun UnloadedNotebook() {
    EditorContent(
      reading = EditorContentReading(
        state = EditorUiState(loaded = false),
        cellInput = FocusedCellInput(),
        listState = rememberLazyListState(),
        headFocus = remember { FocusRequester() },
      ),
      asks = EditorContentAsks(
        cells = EditorCellAsks(
          onRunCell = {},
          onStop = {},
          onAnswerInput = { _, _ -> },
          onEditCell = { _, _ -> },
          onToggleBreakpoint = { _, _ -> },
          completionsAt = { _, _, _ -> CompletionResult(emptyList(), 0, 0) },
          onCellAction = { _, _, _ -> },
          onCellFocusChanged = { _, _ -> },
          onToggleSelected = {},
          onMarkdownEditRequested = {},
        ),
        onCellFrameFocused = {},
        onSetCondition = { _, _, _ -> },
        onNotebookChord = {},
        onAddCell = { _ -> },
      ),
    )
  }
}
