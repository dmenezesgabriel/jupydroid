package com.jupydroid.app

import androidx.navigation3.runtime.NavKey
import com.jupydroid.app.domain.model.BASE_SPACE
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The reveal-don't-reopen rule, on its own, where the cases are cheap to state.
 *
 * The device half is `NotebookNavigationTest.tappingTheSameNotebookTwiceOpensOneEditor`; this is
 * the half that says what "already open" means when it is not the notebook on top.
 *
 * The stack holds **every** open document, the way JupyterLab's main area holds every
 * open tab: opening a second document pushes it, and opening one already in the stack moves it to
 * the top rather than duplicating it - two equal keys would share one `contentKey`, one
 * `ViewModelStore` and one `SaveableStateHolder` slot.
 */
class NotebookBackStackTest {
  @Test
  fun openingANotebookPushesItsEditor() {
    val backStack = mutableListOf<NavKey>(Explorer(BASE_SPACE.id))

    backStack.openNotebook("nb-1")

    assertEquals(listOf(Explorer(BASE_SPACE.id), Editor("nb-1")), backStack)
  }

  @Test
  fun openingTheNotebookAlreadyOnTopChangesNothing() {
    val backStack = mutableListOf<NavKey>(Explorer(BASE_SPACE.id), Editor("nb-1"))

    backStack.openNotebook("nb-1")

    assertEquals(listOf(Explorer(BASE_SPACE.id), Editor("nb-1")), backStack)
  }

  /**
   * A second notebook **stacks**: both stay open, the way `shell.add(widget, 'main')` adds a tab
   * rather than closing the current one. Keeping `Editor(a)`'s entry is also what keeps its
   * ViewModel - and with it the kernel session - alive underneath.
   */
  @Test
  fun openingADifferentNotebookKeepsTheOneOpen() {
    val backStack = mutableListOf<NavKey>(Explorer(BASE_SPACE.id), Editor("nb-1"))

    backStack.openNotebook("nb-2")

    assertEquals(listOf(Explorer(BASE_SPACE.id), Editor("nb-1"), Editor("nb-2")), backStack)
  }

  /**
   * Reopening a document already in the stack **promotes** it to the top rather than duplicating
   * it - the activate-half of `openOrReveal` (`packages/docmanager/src/manager.ts:481-503`), and
   * the one thing a stack of tabs still cannot do: hold two equal keys.
   */
  @Test
  fun reopeningAnOpenNotebookPromotesItToTheTop() {
    val backStack = mutableListOf<NavKey>(Explorer(BASE_SPACE.id), Editor("nb-1"), Editor("nb-2"))

    backStack.openNotebook("nb-1")

    assertEquals(listOf(Explorer(BASE_SPACE.id), Editor("nb-2"), Editor("nb-1")), backStack)
  }

  /**
   * `openOrReveal` matches a widget by its context's **current** path - `manager.ts:481-503`
   * reaches the match through `_contextsForPath`, which filters on the path a context lives at
   * *now*. A `NavKey` cannot ask that: it keeps only the path it was opened under (its
   * `contentKey` is what keeps the entry's `ViewModelStore`), so a document renamed since it
   * opened answers to a path the stack has never seen. Opening by live path asks [OpenDocuments]
   * for the `openedAs` the stack still knows - a second `Editor` entry for the same file would
   * be a second ViewModel and a second autosave on one document.
   */
  @Test
  fun openingARenamedDocumentRevealsItInsteadOfOpeningItAgain() {
    val open = OpenDocuments()
    val document = MovedOpenDocument(DocumentOpening("a.ipynb"))
    open.opened(document)
    val backStack = mutableListOf<NavKey>(Explorer(BASE_SPACE.id), Editor("a.ipynb"))

    // The `changes` adoption: the file was renamed beside its open document, which re-keyed.
    document.path = "b.ipynb"
    backStack.openDocument("b.ipynb", open)

    assertEquals(listOf(Explorer(BASE_SPACE.id), Editor("a.ipynb")), backStack)
  }

  /**
   * A path nothing is open on falls through the reveal and opens by its own suffix, exactly as
   * [openNotebook]/[openFile] always did.
   */
  @Test
  fun openingAPathNothingIsOpenOnPushesByItsSuffix() {
    val backStack = mutableListOf<NavKey>(Explorer(BASE_SPACE.id), Editor("a.ipynb"))

    backStack.openDocument("b.ipynb", OpenDocuments())
    assertEquals(listOf(Explorer(BASE_SPACE.id), Editor("a.ipynb"), Editor("b.ipynb")), backStack)

    backStack.openDocument("c.py", OpenDocuments())
    assertEquals(listOf(Explorer(BASE_SPACE.id), Editor("a.ipynb"), Editor("b.ipynb"), FileEditor("c.py")), backStack)
  }

  /** A plain file opens the same way a notebook does: pushed onto whatever is open. */
  @Test
  fun openingAFilePushesItsEditor() {
    val backStack = mutableListOf<NavKey>(Explorer(BASE_SPACE.id), Explorer(BASE_SPACE.id))

    backStack.openFile("data.csv")

    assertEquals(listOf(Explorer(BASE_SPACE.id), Explorer(BASE_SPACE.id), FileEditor("data.csv")), backStack)
  }

  @Test
  fun openingTheFileAlreadyOnTopChangesNothing() {
    val backStack = mutableListOf<NavKey>(Explorer(BASE_SPACE.id), Explorer(BASE_SPACE.id), FileEditor("data.csv"))

    backStack.openFile("data.csv")

    assertEquals(listOf(Explorer(BASE_SPACE.id), Explorer(BASE_SPACE.id), FileEditor("data.csv")), backStack)
  }

  @Test
  fun openingADifferentFileStacksOnTheOneOpen() {
    val backStack = mutableListOf<NavKey>(Explorer(BASE_SPACE.id), Explorer(BASE_SPACE.id), FileEditor("a.csv"))

    backStack.openFile("b.csv")

    assertEquals(
      listOf(Explorer(BASE_SPACE.id), Explorer(BASE_SPACE.id), FileEditor("a.csv"), FileEditor("b.csv")),
      backStack,
    )
  }

  /**
   * The two document kinds stack on each other - a notebook and a plain file are both main-area
   * tabs, and neither closes the other.
   */
  @Test
  fun openingANotebookStacksOnAPlainFileAndViceVersa() {
    val fromFile = mutableListOf<NavKey>(Explorer(BASE_SPACE.id), Explorer(BASE_SPACE.id), FileEditor("a.py"))
    fromFile.openNotebook("nb-1")
    assertEquals(listOf(Explorer(BASE_SPACE.id), Explorer(BASE_SPACE.id), FileEditor("a.py"), Editor("nb-1")), fromFile)

    val fromNotebook = mutableListOf<NavKey>(Explorer(BASE_SPACE.id), Explorer(BASE_SPACE.id), Editor("nb-1"))
    fromNotebook.openFile("a.py")
    assertEquals(
      listOf(Explorer(BASE_SPACE.id), Explorer(BASE_SPACE.id), Editor("nb-1"), FileEditor("a.py")),
      fromNotebook,
    )
  }

  /**
   * The same notebook, already open **beneath** whatever is on top, is promoted rather than
   * duplicated. `lastOrNull() == document` only ever checked the top, so a notebook one level
   * deeper survived a swap of what sat above it and came back a second time on the next
   * [openNotebook] for the same id. Two entries would then
   * share one `contentKey` ([openNotebook]'s own doc comment), and popping either would clear
   * `ViewModelStore`/`SaveableStateHolder` state the other was still relying on.
   */
  @Test
  fun reopeningANotebookStackedBeneathSomethingElsePromotesItInstead() {
    val backStack = mutableListOf<NavKey>(Explorer(BASE_SPACE.id), Editor("nb-1"), Terminal("1"))

    backStack.openNotebook("nb-1")

    assertEquals(listOf(Explorer(BASE_SPACE.id), Terminal("1"), Editor("nb-1")), backStack)
  }
}
