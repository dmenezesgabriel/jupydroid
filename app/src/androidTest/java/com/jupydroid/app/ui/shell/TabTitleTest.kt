package com.jupydroid.app.ui.shell

import androidx.compose.ui.test.assertIsDisplayed
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.Editor
import com.jupydroid.app.FileEditor
import com.jupydroid.app.Terminal
import org.junit.Test
import org.junit.runner.RunWith

/**
 * What a tab's label reads: the shell's own OSC title for a terminal, and a
 * document's live path through a rename.
 */
@RunWith(AndroidJUnit4::class)
class TabTitleTest : MainAreaTabStripFixture() {
  /**
   * The shell's OSC title lands on the tab, not on a panel row - `term.onTitleChange` sets
   * `title.label` (`packages/terminal/src/widget.ts:486-488`), and the label is the strip's.
   * A terminal that has not reported one keeps "Terminal N".
   */
  @Test
  fun aTerminalTabWearsTheShellsReportedTitle() {
    strip(Terminal("1"))

    tab("Terminal 1").assertIsDisplayed()

    liveTitles[Terminal("1")] = "user@tablet:~/reports"
    compose.waitForIdle()

    tab("user@tablet:~/reports").assertIsDisplayed()
  }

  /**
   * A rename that lands while the document is **not** the top entry still retitles its tab:
   * the label reads the document's live `path` - found through `openedAs`, the one address a
   * rename cannot move - not the path the key was opened with.
   */
  @Test
  fun aTabTitleFollowsTheDocumentsLivePathThroughARename() {
    val document = FakeTabDocument("a.ipynb")
    open.opened(document)
    strip(Editor("a.ipynb"), FileEditor("b.py"))

    document.livePath = "renamed.ipynb"
    compose.waitForIdle()

    tab("renamed.ipynb").assertIsDisplayed()
  }
}
