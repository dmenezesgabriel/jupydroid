package com.jupydroid.app.ui.spaces

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.domain.model.SpaceConfig
import com.jupydroid.app.ui.setThemedContent
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

/**
 * The one line a stopped Space's Settings draws above its install sections: what the Space's last
 * update still has to re-add, in the section's own small text and with nothing to press
 * (`app/src/main/java/com/jupydroid/app/ui/spaces/PendingRestoreLine.kt`).
 *
 * The record's read is [PendingRestoreViewModelTest]'s; this holds what only a composition can:
 * that the names reach the screen as one readable string, and that an empty record draws nothing
 * at all.
 */
@RunWith(AndroidJUnit4::class)
class SpaceSettingsDialogRestorePendingTest {
  @get:Rule val compose = createComposeRule()

  @Test
  fun theLineNamesWhatTheUpdateStillOwes() {
    show(PendingRestoreState(names = listOf("gcc", "jq", "nodejs")))
    assertText(PENDING_RESTORE_PREFIX + "gcc, jq, nodejs")
  }

  /** Nothing pending is the ordinary state after a restore: the section keeps its own top. */
  @Test
  fun anEmptyRecordDrawsNoLine() {
    show(PendingRestoreState())
    val none = compose.onAllNodesWithText(PENDING_RESTORE_PREFIX, substring = true)
    none.assertCountEquals(0)
  }

  /** A record the Space's shell could not read says so, rather than reading as nothing pending. */
  @Test
  fun anUnreadableRecordSaysWhy() {
    show(PendingRestoreState(failure = "the Space's shell did not run"))
    assertText("the Space's shell did not run")
  }

  /** The one node carrying exactly [text] exists - the dialog's text area composes all of it. */
  private fun assertText(text: String) {
    val node = compose.onNodeWithText(text)
    node.assertExists()
  }

  private fun show(restorePending: PendingRestoreState) {
    compose.setThemedContent {
      SpaceSettingsDialog(
        reading = SpaceSettingsDialogReading(space = thesis, restorePending = restorePending),
        asks = SpaceSettingsDialogAsks(onSave = {}, onDismiss = {}),
      )
    }
  }

  private companion object {
    val thesis = SpaceConfig(id = "space-1", name = "Thesis", created = Instant.EPOCH)
  }
}
