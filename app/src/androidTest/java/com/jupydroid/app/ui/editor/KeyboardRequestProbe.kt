package com.jupydroid.app.ui.editor

import android.view.inputmethod.EditorInfo
import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.ComposeContentTestRule
import androidx.compose.ui.test.performClick
import com.jupydroid.app.ui.setThemedContent
import kotlinx.coroutines.awaitCancellation

private const val KEYBOARD_REQUEST_TIMEOUT_MS = 5_000L

/**
 * The `inputType` [field] hands the keyboard once tapped, read off the [EditorInfo] through
 * Compose's own interception hook rather than assumed from the options the field wrote.
 *
 * ```
 * val asked = compose.inputTypeAskedBy {
 *   CodeCellField(state = rememberTextFieldState(), asks = CellFieldAsks(onSourceEdited = {}))
 * }
 * ```
 */
fun ComposeContentTestRule.inputTypeAskedBy(field: @Composable () -> Unit): Int {
  var asked: EditorInfo? = null

  setThemedContent {
    InterceptingField(field) { asked = it }
  }
  onNode(hasSetTextAction()).performClick()
  waitUntil(KEYBOARD_REQUEST_TIMEOUT_MS) { asked != null }
  return requireNotNull(asked).inputType
}

/** The field behind the interceptor: the keyboard request it creates is the answer the probe reads. */
@Composable
@OptIn(ExperimentalComposeUiApi::class)
private fun InterceptingField(field: @Composable () -> Unit, onEditorInfo: (EditorInfo) -> Unit) {
  InterceptPlatformTextInput(
    interceptor = { request, _ ->
      onEditorInfo(EditorInfo().also { request.createInputConnection(it) })
      awaitCancellation()
    },
  ) { field() }
}
