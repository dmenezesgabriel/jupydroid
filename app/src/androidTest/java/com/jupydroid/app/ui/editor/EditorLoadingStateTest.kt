package com.jupydroid.app.ui.editor

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.domain.model.IndentUnit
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
      state = EditorUiState(loaded = false),
      onRunCell = {},
      onStopCell = {},
      onAnswerInput = { _, _ -> },
      onEditCell = { _, _ -> },
      onToggleBreakpoint = { _, _ -> },
      onSetCondition = { _, _, _ -> },
      completionsAt = { _, _, _ -> CompletionResult(emptyList(), 0, 0) },
      hoverAt = { _, _, _ -> null },
      signatureHelpAt = { _, _, _ -> null },
      onCellAction = { _, _, _ -> },
      onCellFocusChanged = { _, _ -> },
      onToggleSelected = {},
      onMarkdownEditRequested = {},
      cellInput = FocusedCellInput(),
      autoClosingBrackets = true,
      indentUnit = IndentUnit.SPACES_4,
      lineNumbersShown = false,
      codeFontSizeSp = 14,
      wrapEnabled = true,
      completionEnabled = true,
      tocNumbering = TocNumbering(),
      tocHeadings = emptyList(),
      listState = rememberLazyListState(),
      headFocus = remember { FocusRequester() },
      onCellFrameFocused = {},
      onCaretLanded = {},
      onCaretTaken = {},
      onNotebookChord = {},
      onAddCell = { _ -> },
    )
  }
}
