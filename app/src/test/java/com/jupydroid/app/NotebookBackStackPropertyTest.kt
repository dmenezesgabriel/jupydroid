package com.jupydroid.app

import androidx.navigation3.runtime.NavKey
import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.model.idBeside
import com.jupydroid.app.property.StatefulRuns
import org.jetbrains.jetCheck.Generator
import org.jetbrains.jetCheck.ImperativeCommand
import org.jetbrains.jetCheck.IntDistribution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The main area over the class of open/close/rename sequences a session produces, rather than the
 * one sequence a report carried (ADR-0211, ADR-0213).
 *
 * The model is the reference's tab bar, not this app's code: `labShell.widgets('main')` holds every
 * open tab, `activateById` changes which is current without moving it, and a close re-selects the
 * next tab in opening order, else the previous one (`TabBar._onTabCloseRequested`'s currentIndex
 * adjustment). Every step is checked, not just the last, so a shrunk counterexample reads as the
 * call that broke an invariant.
 *
 * What a key may answer to is part of the same surface: a tab keeps the path it opened under
 * (`contentKey` keys its `ViewModelStore`) while [liveDocumentPath] reports where its document lives
 * now, and [reconcileOpenTabs] drops both per-key maps' dead entries - the class whose defect was a
 * renamed tab's row left unmarked and a reopened name marked by the tab that left it.
 */
class NotebookBackStackPropertyTest {
  @Test
  fun aRunOfOpensAndClosesKeepsOneEntryPerTabAndACloseRevealsItsNeighbour() {
    StatefulRuns.scenarios {
      val world = MainAreaWorld(OPENING_AND_CLOSING)
      ImperativeCommand { environment -> world.run(environment) }
    }
  }

  @Test
  fun aRenamedTabAnswersToItsLivePathAndALivePathDiesWithItsTab() {
    StatefulRuns.scenarios {
      val world = MainAreaWorld(RENAMING)
      ImperativeCommand { environment -> world.run(environment) }
    }
  }
}

/** Everything a session can do to the main area that this model knows about. */
private enum class MainAreaStep {
  OPEN,
  OPEN_TERMINAL,
  OPEN_CONSOLE,
  OPEN_STANDALONE_CONSOLE,
  OPEN_SETTINGS,
  OPEN_LAUNCHER,
  ACTIVATE,
  CLOSE,
  RENAME,
  REVEAL_LIVE,
}

private val OPENING_AND_CLOSING = listOf(
  MainAreaStep.OPEN,
  MainAreaStep.OPEN_TERMINAL,
  MainAreaStep.OPEN_CONSOLE,
  MainAreaStep.OPEN_STANDALONE_CONSOLE,
  MainAreaStep.OPEN_SETTINGS,
  MainAreaStep.OPEN_LAUNCHER,
  MainAreaStep.ACTIVATE,
  MainAreaStep.CLOSE,
)

private val RENAMING = listOf(
  MainAreaStep.OPEN,
  MainAreaStep.RENAME,
  MainAreaStep.REVEAL_LIVE,
  MainAreaStep.ACTIVATE,
  MainAreaStep.CLOSE,
)

/**
 * One session's main area: the stack, the strip's opening order, the live paths and titles the
 * shell keeps beside it, and the documents' registry.
 *
 * A step replays what the app does for it - the strip writes a renamed document's new path into
 * the map, the registry adopts the document's own `path` - then [after] checks the invariants every
 * step must leave behind.
 */
private class MainAreaWorld(private val steps: List<MainAreaStep>) {
  private val stack = mutableListOf<NavKey>(Explorer(BASE_SPACE.id))
  private val openDocuments = OpenDocuments()
  private val opened = mutableMapOf<DocumentOpening, MovedOpenDocument>()
  private val livePaths = mutableMapOf<NavKey, String>()
  private val liveTitles = mutableMapOf<NavKey, String>()

  /** What each still-open tab was renamed to, so a reconcile that over-drops cannot hide. */
  private val renamed = mutableMapOf<NavKey, String>()
  private var stripOrder: List<NavKey> = emptyList()
  private var tabs: List<NavKey> = emptyList()

  fun run(environment: ImperativeCommand.Environment) {
    environment.executeCommands(IntDistribution.uniform(0, COMMANDS), commands())
  }

  private fun commands(): Generator<ImperativeCommand> = Generator.anyOf(steps.map(::commandOf))

  private fun commandOf(step: MainAreaStep): Generator<ImperativeCommand> = when (step) {
    MainAreaStep.OPEN -> telling(path(), ::open)
    MainAreaStep.OPEN_TERMINAL -> telling(terminalName(), ::openTerminal)
    MainAreaStep.OPEN_CONSOLE -> telling(path(), ::openConsole)
    MainAreaStep.OPEN_STANDALONE_CONSOLE -> telling(path(), ::openStandalone)
    MainAreaStep.OPEN_SETTINGS -> Generator.constant(ImperativeCommand { reachSettings() })
    MainAreaStep.OPEN_LAUNCHER -> Generator.constant(ImperativeCommand { reachLauncher() })
    MainAreaStep.ACTIVATE -> telling(index(), ::activate)
    MainAreaStep.CLOSE -> telling(index(), ::close)
    MainAreaStep.RENAME -> telling(index(), names(), ::rename)
    MainAreaStep.REVEAL_LIVE -> telling(index(), ::reveal)
  }

  private fun <A> telling(drawn: Generator<A>, act: (A) -> Unit): Generator<ImperativeCommand> =
    drawn.map { value -> ImperativeCommand { act(value) } }

  private fun <A, B> telling(
    first: Generator<A>,
    second: Generator<B>,
    act: (A, B) -> Unit,
  ): Generator<ImperativeCommand> = Generator.zipWith(first, second) { a, b -> ImperativeCommand { act(a, b) } }

  private fun open(path: String) {
    stack.openDocument(path, openDocuments)
    after("open('$path')")
  }

  private fun openTerminal(name: String) {
    stack.openTerminal(name)
    for (tab in stack.mainAreaTabs()) {
      if (tab is Terminal && tab.name == name) liveTitles[tab] = "bash"
    }
    after("openTerminal('$name')")
  }

  private fun openConsole(path: String) {
    stack.openConsole(path)
    after("openConsole('$path')")
  }

  private fun openStandalone(path: String) {
    stack.openStandaloneConsole(path, "Console $path")
    after("openStandaloneConsole('$path')")
  }

  private fun reachSettings() {
    stack.openSettings()
    after("openSettings()")
  }

  private fun reachLauncher() {
    stack.openLauncher()
    after("openLauncher()")
  }

  private fun activate(at: Int) {
    if (tabs.isEmpty()) return after("activate with no tab open")
    val target = tabs[at % tabs.size]
    stack.activateMainAreaTab(target)
    assertEquals("activate($target) left another tab on top", target, stack.lastOrNull())
    val now = stack.mainAreaTabs()
    assertEquals("activate($target) changed the tab count", tabs.size, now.size)
    after("activate($target)")
  }

  private fun close(at: Int) {
    if (tabs.isEmpty()) return after("close with no tab open")
    val target = tabs[at % tabs.size]
    val wasCurrent = stack.lastOrNull() == target
    val expected = neighbourOf(target)
    val topBefore = stack.lastOrNull()
    stack.closeMainAreaTab(target, stripOrder)
    val top = stack.lastOrNull()
    if (!wasCurrent) assertEquals("a background close of $target changed the top", topBefore, top)
    if (wasCurrent && expected != null) assertEquals("a close of $target revealed", expected, top)
    if (wasCurrent && expected == null) assertLeftTheBrowser(target, top)
    forget(target)
    after("close($target)")
  }

  /** The tab a close re-selects: the next one in opening order, else the previous - Lumino moves
   * `currentIndex` to what now sits at the closed one's place, or to the new last tab. */
  private fun neighbourOf(target: NavKey): NavKey? {
    val at = stripOrder.indexOf(target)
    val survivors = stripOrder.filter { it != target }
    return survivors.firstOrNull { stripOrder.indexOf(it) > at } ?: survivors.lastOrNull()
  }

  /**
   * A document moved to [name] in the folder it lives in. A name another tab already answers to is
   * refused, as `renameFile` refuses a taken one - the world does not invent a state the app cannot
   * reach.
   */
  private fun rename(at: Int, name: String) {
    val withPaths = tabs.filter { it.documentOpening() != null }
    if (withPaths.isEmpty()) return after("a rename with no document open")
    val target = withPaths[at % withPaths.size]
    val opening = target.documentOpening()!!
    val moved = idBeside(livePathOf(target) ?: opening.path, name)
    if (tabs.any { it != target && livePathOf(it) == moved }) {
      return after("a rename of $target to '$moved', which another tab holds")
    }
    documentOf(opening).path = moved
    livePaths[target] = moved
    renamed[target] = moved
    after("a rename of $target to '$moved'")
  }

  /** `docmanager:open` on a path a tab answers to: revealed, never a second tab. */
  private fun reveal(at: Int) {
    if (tabs.isEmpty()) return after("a reveal with no tab open")
    val target = tabs[at % tabs.size]
    val path = livePathOf(target) ?: return after("a reveal of $target, which has no path")
    stack.openDocument(path, openDocuments)
    val now = stack.mainAreaTabs()
    assertEquals("a reveal of '$path' changed the tab count", tabs.size, now.size)
    assertEquals("a reveal of '$path' left another tab on top", target, stack.lastOrNull())
    after("a reveal of '$path'")
  }

  /**
   * The invariants every step must leave: one entry per open tab, the strip exactly those in a
   * stable order, and the two per-key maps naming open tabs only.
   */
  private fun after(what: String) {
    val openedNow = stack.mainAreaTabs()
    assertEquals("$what: the same key is open twice", openedNow.distinct(), openedNow)
    val reseeded = openedNow.orderedAsOpened(stripOrder)
    assertEquals("$what: the strip lost or invented a tab", openedNow.toSet(), reseeded.toSet())
    assertEquals("$what: the strip repeats a tab", reseeded.distinct(), reseeded)
    assertEquals(
      "$what: the tabs that stayed open changed order",
      stripOrder.filter { it in reseeded },
      reseeded.filter { it in stripOrder },
    )
    stripOrder = reseeded
    tabs = openedNow
    reconcile(what)
  }

  /**
   * The per-pass reconcile, then the surface it feeds: every live path and title names an open tab,
   * an open tab keeps the path it was renamed to, and a document's title is that path's leaf.
   */
  private fun reconcile(what: String) {
    reconcileOpenTabs(stripOrder, mutableListOf(), liveTitles, livePaths)
    assertMapsNameOpenTabs(what)
    for (tab in stripOrder) {
      val live = tab.liveDocumentPath(livePaths) ?: continue
      assertEquals("$what: $tab answers to another path", livePathOf(tab), live)
      assertTrue("$what: $tab answers to a blank path", live.isNotBlank())
      assertEquals("$what: $tab's title", live.substringAfterLast('/'), tab.mainAreaTabTitle(livePaths))
    }
  }

  /**
   * Both maps after the reconcile, in both directions: nothing names a tab that closed, and no open
   * tab lost the entry its rename wrote - a fallback to the opening path would hide that half.
   */
  private fun assertMapsNameOpenTabs(what: String) {
    val pathKeys = livePaths.keys
    val stalePaths = pathKeys.filter { it !in stripOrder }
    assertTrue("$what: a live path outlived its tab: $stalePaths", stalePaths.isEmpty())
    val titleKeys = liveTitles.keys
    val staleTitles = titleKeys.filter { it !in stripOrder }
    assertTrue("$what: a title outlived its tab: $staleTitles", staleTitles.isEmpty())
    val lost = renamed.filter { (tab, path) -> tab in stripOrder && livePaths[tab] != path }
    assertTrue("$what: the reconcile dropped an open tab's live path: ${lost.keys}", lost.isEmpty())
  }

  /** Where a tab's document lives now, by the map first and the path it opened under second. */
  private fun livePathOf(tab: NavKey): String? = livePaths[tab] ?: openedPathOf(tab)

  private fun openedPathOf(tab: NavKey): String? {
    val opening = tab.documentOpening() ?: return null
    return opening.path
  }

  private fun documentOf(opening: DocumentOpening): MovedOpenDocument {
    val already = opened[opening]
    if (already != null) return already
    val document = MovedOpenDocument(opening)
    opened[opening] = document
    openDocuments.opened(document)
    return document
  }

  /**
   * A tab that closed took its document's registration with it; its live entries are the
   * reconcile's to drop, never this world's - a world that dropped them itself would prove nothing
   * about the pass the shell runs.
   */
  private fun forget(tab: NavKey) {
    val opening = tab.documentOpening() ?: return
    val document = opened.remove(opening) ?: return
    openDocuments.closed(document)
    renamed.remove(tab)
  }

  private fun path(): Generator<String> = Generator.sampledFrom(PATHS)

  private fun terminalName(): Generator<String> = Generator.sampledFrom(TERMINAL_NAMES)

  private fun names(): Generator<String> = Generator.sampledFrom(RENAME_NAMES)

  private fun index(): Generator<Int> = Generator.integers(0, MOST_TABS - 1)

  private companion object {
    val PATHS = listOf("a.ipynb", "reports/a.ipynb", "notes.txt", "reports/notes.txt")
    val TERMINAL_NAMES = listOf("1", "2", "3")
    val RENAME_NAMES = listOf("b.ipynb", "b.txt", "final.ipynb")
  }
}

/** A close that left no survivor must leave the browser current, never a closed document. */
private fun assertLeftTheBrowser(closed: NavKey, top: NavKey?) {
  assertTrue("a close of the last tab, $closed, left $top current", top == null || !top.isDocument())
}

/** Commands in one scenario - the bound the other scenario suites put on their worlds too. */
private const val COMMANDS = 24

/** The most tabs a generated index can mean; a smaller strip wraps it, as the other suites do. */
private const val MOST_TABS = 8
