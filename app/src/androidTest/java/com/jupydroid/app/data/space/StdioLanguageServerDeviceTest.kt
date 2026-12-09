package com.jupydroid.app.data.space

import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.jupydroid.app.data.disk.DiskSpaceRepository
import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.model.Cell
import com.jupydroid.app.domain.model.CellKind
import com.jupydroid.app.domain.model.IndentUnit
import com.jupydroid.app.domain.port.LanguagePosition
import com.jupydroid.app.domain.port.LanguageRange
import com.jupydroid.app.domain.port.LanguageServerPort
import com.jupydroid.app.domain.port.formattingOptions
import com.jupydroid.app.ui.editor.NotebookVirtualDocument
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import kotlin.time.Duration.Companion.seconds

/**
 * **The adapter drives the real `pylsp` the rootfs ships.**
 *
 * [LanguageServerDeviceTest] proves the premises - the console script execs and answers over
 * stdio. This proves what the editor plugs into: [StdioLanguageServer] as the app composes it
 * (`baseSpaceLanguageServerPort` does this same wiring), a full session through the port rather
 * than raw frames -
 * `initialize`, `didOpen`, a `textDocument/completion` jedi answers with real results, then
 * `shutdown`/`exit` ending the process with nothing refused.
 *
 * ```
 * ANDROID_SERIAL=TABLET_SERIAL ./gradlew :app:connectedDebugAndroidTest \
 *   -Pandroid.testInstrumentationRunnerArguments.class=com.jupydroid.app.data.space.StdioLanguageServerDeviceTest
 * ```
 */
@RunWith(AndroidJUnit4::class)
class StdioLanguageServerDeviceTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val baseDir by lazy { baseSpaceDir(context) }
  private val spaceRepository by lazy { DiskSpaceRepository(spacesDir(context), spaceImageInstaller(context)) }

  @Before
  fun onlyWhereASpaceCanRun() {
    assumeTrue(
      "no rootfs ships for ${Build.SUPPORTED_ABIS.first()}, so there is no language server to run",
      runCatching { SpaceAbi.of(Build.SUPPORTED_ABIS.first()) }.isSuccess,
    )
    runBlocking { baseSpaceInstaller(context).installIfNeeded() }
  }

  /**
   * The whole session, one process: handshake declares completions, a document opens, a real
   * `os.path.jo|` completion comes back naming `join`, and stop() leaves no interpreter behind.
   * `pylsp --version` answered none of this - a server that starts and then does nothing is
   * exactly the failure a port hides, so the port is what is tested.
   */
  @Test(timeout = 120_000)
  fun thePortDrivesARealPylspSession() = runBlocking {
    val languageServer = baseSpaceLanguageServerPort(context, spaceRepository)!!
    try {
      assertPylspCompletesJoin(languageServer)
    } finally {
      languageServer.stopAll()
    }
  }

  /**
   * The per-Space Stop ends the process the app started, read from `/proc` rather than trusted to
   * the port's return: the item's measurement is the process list (GAP-226). `spaceProcessTree`
   * finds the Space's proot tracer and every descendant, so both halves of the `pylsp` pair are
   * covered.
   */
  @Test(timeout = 120_000)
  fun stop_endsTheRealPylspProcess() = runBlocking {
    val languageServer = baseSpaceLanguageServerPort(context, spaceRepository)!!
    try {
      languageServer.capabilities(BASE_SPACE)
      awaitPylsp(gone = false)
      languageServer.stop(BASE_SPACE)
      awaitPylsp(gone = true)
    } finally {
      languageServer.stopAll()
    }
  }

  /**
   * A later cell's import is not a style error: the document is a notebook, and the settings the
   * port sends tell the server that. Without them pycodestyle answers `E402` for this document.
   */
  /**
   * The notebook's own document draws none of the false positives: its magic line is masked before
   * the port sends it, and a later cell's import is not `E402` under the settings the port sends.
   */
  @Test(timeout = 120_000)
  fun aNotebooksMagicAndImports_drawNoFalseDiagnostics() = runBlocking {
    val languageServer = baseSpaceLanguageServerPort(context, spaceRepository)!!
    try {
      val notebook = NotebookVirtualDocument(
        "lsp-rules.ipynb",
        listOf(
          Cell("warm-up", CellKind.CODE, "x = 1"),
          Cell("magic", CellKind.CODE, "%pip install -q tabulate"),
          Cell("imports", CellKind.CODE, "import tabulate as tb\n\ntb"),
          Cell("unused", CellKind.CODE, "import json"),
        ),
      )
      val messages = diagnosticsFor(languageServer, notebook.text, notebook.uri)

      assertOnlyTheRealWarning(messages)
    } finally {
      languageServer.stopAll()
    }
  }

  /**
   * Completion resolves against the *kernel's* user base, not `pylsp`'s own musl one: the module is
   * written where the gnu kernel's `%pip` installs, and only the settings that name the kernel's
   * interpreter and environment make jedi see it.
   */
  @Test(timeout = 180_000)
  fun completion_resolvesTheKernelsUserBase() = runBlocking {
    val module = kernelUserBaseModule()
    val languageServer = baseSpaceLanguageServerPort(context, spaceRepository)!!
    try {
      val labels = completionsFor(languageServer, "import jupydroid_lsp_probe as p\n\np.\n")

      assertTrue("jedi must resolve against the kernel's user base - got $labels", hasProbeMember(labels))
    } finally {
      languageServer.stopAll()
      module.delete()
    }
  }

  /** The marks a document draws once its first publication lands. */
  private suspend fun CoroutineScope.diagnosticsFor(
    languageServer: LanguageServerPort,
    text: String,
    uri: String,
  ): List<String> {
    val diagnostics = languageServer.diagnostics
    val received = async { diagnostics.first { pushed -> pushed.uri == uri } }
    languageServer.openDocument(BASE_SPACE, uri, "python", text, kernel = "python3")
    val pushed = withTimeout(60.seconds) { received.await() }
    val marks = pushed.diagnostics
    return marks.map { diagnostic -> diagnostic.message }
  }

  /** The completion labels a document draws in the kernel's environment. */
  private suspend fun completionsFor(languageServer: LanguageServerPort, text: String): List<String> {
    val uri = "file:///home/jupydroid/kernel-env-probe.py"
    languageServer.openDocument(BASE_SPACE, uri, "python", text, kernel = "python3")
    val items = languageServer.completion(BASE_SPACE, uri, LanguagePosition(line = 2, character = 2))
    return items.map { item -> item.label }
  }

  /** A module in the gnu kernel's user base - where its `%pip` installs, and jedi's probe reads. */
  private fun kernelUserBaseModule(): File {
    val module = File(baseDir, "pkgs-gnu/lib/python3.12/site-packages/jupydroid_lsp_probe.py")
    val parent = module.parentFile
    parent?.mkdirs()
    module.writeText("def probe_member():\n    return 42\n")
    return module
  }

  /** Whether any label names a member only the kernel's user base holds. */
  private fun hasProbeMember(labels: List<String>): Boolean = labels.any { label -> label.startsWith("probe_member") }

  /**
   * The document's only legitimate finding is the unused import: pyflakes' `F401` on `import json`.
   * Nothing about the magic, its line, or the later import's place.
   */
  private fun assertOnlyTheRealWarning(messages: List<String>) {
    val unused = messages.filter { message -> "imported but unused" in message }
    assertEquals("only pyflakes' unused-import warning may remain: $messages", 1, unused.size)
    assertEquals("no other mark may remain: $messages", 1, messages.size)
  }

  /** Waits until the uid holds (or no longer holds) a `pylsp`. */
  private suspend fun awaitPylsp(gone: Boolean) = withTimeout(30.seconds) {
    while (pylspProcesses().isEmpty() != gone) delay(100)
  }

  /**
   * Every `pylsp` this uid sees - the tracer names it and the guest carries the script. Read from
   * the whole uid rather than `spaceProcessTree`, because the tree's root match is about a Space's
   * `jupyter_server`; the test is this run's only `pylsp` starter, and the driver's `ps` names the
   * Space's root for the end-to-end reading.
   */
  private fun pylspProcesses(): List<LiveProcess> = liveProcesses().filter { "pylsp" in it.command }

  /** A handshake, `os.path.jo|`, and `join` back as a function carrying its sortText. */
  private suspend fun assertPylspCompletesJoin(languageServer: LanguageServerPort) {
    val capabilities = languageServer.capabilities(BASE_SPACE)
    assertTrue("pylsp must declare completionProvider, or completion has no source", capabilities.completionProvider)

    val uri = "file:///home/jupydroid/session-probe.py"
    languageServer.openDocument(BASE_SPACE, uri, "python", "import os\nos.path.jo\n")
    val items = languageServer.completion(BASE_SPACE, uri, LanguagePosition(line = 1, character = 10))

    assertTrue(
      "jedi offered nothing for `os.path.jo` - got ${items.map { it.label }}",
      items.any { it.label.startsWith("join") },
    )
    // The row reads the signature-resolved label and is ordered/tinted by the server's own
    // sortText/kind - [LspSurfaceProbeTest] measured kind=3, sortText="ajoin" for this item.
    val join = items.first { it.label.startsWith("join") }
    assertEquals("pylsp must name join a function (CompletionItemKind 3)", 3, join.kind)
    assertTrue("pylsp must send sortText for ordering - got ${join.sortText}", !join.sortText.isNullOrEmpty())
  }

  /**
   * A `didOpen` carrying an undefined name makes the real `pylsp` push a
   * `textDocument/publishDiagnostics` - pyflakes' own `undefined name` - arriving typed on the
   * port's stream, never requested. A scripted server can only pretend to lint; this is the
   * lint.
   */
  @Test(timeout = 120_000)
  fun publishDiagnosticsFromRealPylsp_arrivesOnThePortStream() = runBlocking {
    val languageServer = baseSpaceLanguageServerPort(context, spaceRepository)!!
    try {
      awaitPylspDiagnostics(languageServer)
    } finally {
      languageServer.stopAll()
    }
  }

  /** A pushed `publishDiagnostics` naming the undefined symbol, typed on the port's own stream. */
  private suspend fun CoroutineScope.awaitPylspDiagnostics(languageServer: LanguageServerPort) {
    val uri = "file:///home/jupydroid/diagnostics-probe.py"
    val received = async { languageServer.diagnostics.first { it.uri == uri } }
    languageServer.openDocument(BASE_SPACE, uri, "python", "print(never_defined_lsp_name)\n")

    val pushed = withTimeout(60.seconds) { received.await() }

    assertTrue(
      "pylsp reported nothing about the undefined name - got ${pushed.diagnostics}",
      pushed.diagnostics.any { it.message.contains("never_defined_lsp_name") },
    )
  }

  /**
   * `textDocument/hover` on a name the document defines makes the real `pylsp` answer
   * its markdown - jedi's fenced signature plus docstring - typed through the port, and `null`
   * where nothing is defined. A scripted server can only pretend to know a symbol; this is the
   * knowing.
   */
  @Test(timeout = 120_000)
  fun hoverOnADefinedName_answersItsMarkdown() = runBlocking {
    val languageServer = baseSpaceLanguageServerPort(context, spaceRepository)!!
    try {
      val uri = "file:///home/jupydroid/hover-probe.py"
      languageServer.openDocument(
        BASE_SPACE,
        uri,
        "python",
        "def compute_total(values):\n    return sum(values)\n\ncompute_total([1, 2])\n",
      )

      val hover = languageServer.hover(BASE_SPACE, uri, LanguagePosition(line = 3, character = 4))

      assertTrue("pylsp answered nothing for compute_total", hover != null)
      assertTrue(
        "expected the signature in the markup - got ${hover!!.contents.value.take(80)}",
        hover.contents.value.contains("compute_total"),
      )

      // pylsp's own off-symbol reply is `{"contents": ""}` (its hover.py), which the wire
      // reads as nothing-to-show rather than an empty card.
      val nothing = languageServer.hover(BASE_SPACE, uri, LanguagePosition(line = 2, character = 0))
      assertEquals("an empty line has no symbol to describe", null, nothing)
    } finally {
      languageServer.stopAll()
    }
  }

  /**
   * `textDocument/signatureHelp` inside `os.path.join(` makes the real `pylsp` answer jedi's
   * signature - the reply [LspSurfaceProbeTest] measured byte-for-byte: label
   * `join(path: LiteralString, /, *paths: LiteralString) -> LiteralString`, string-labeled
   * `path`/`paths` parameters, `activeSignature`/`activeParameter` zero. A scripted server
   * can only pretend to know a signature; this is the knowing.
   */
  @Test(timeout = 120_000)
  fun signatureHelpInsideACall_answersTheSignature() = runBlocking {
    val languageServer = baseSpaceLanguageServerPort(context, spaceRepository)!!
    try {
      val capabilities = languageServer.capabilities(BASE_SPACE)
      assertTrue(
        "pylsp must declare signatureHelpProvider, or the signature popup has nothing to show",
        capabilities.signatureHelpProvider,
      )

      val uri = "file:///home/jupydroid/signature-help-probe.py"
      languageServer.openDocument(BASE_SPACE, uri, "python", "import os\nos.path.join(\"a\", \"b\")\n")

      // `os.path.join(` ends at character 13 on line 1; 14 sits the caret inside the call,
      // exactly where the probe asked and got `join(path…)`.
      val help = languageServer.signatureHelp(BASE_SPACE, uri, LanguagePosition(line = 1, character = 14))

      assertTrue("pylsp answered nothing inside os.path.join(", help != null)
      val signature = help!!.signatures.first()
      assertTrue("expected a join( signature - got ${signature.label}", signature.label.startsWith("join("))
      assertEquals("path", signature.parameters.first().label)
    } finally {
      languageServer.stopAll()
    }
  }

  /**
   * `textDocument/definition` on a call site makes the real `pylsp` answer jedi's
   * `Location[]` - the reply [LspSurfaceProbeTest] measured byte-for-byte: one location
   * back into the same
   * document, its range covering the name in the `def` line (chars 4-17 there -
   * `def compute_total`). A scripted server can only pretend to know where a name is
   * defined; this is the knowing.
   */
  @Test(timeout = 120_000)
  fun definitionOnACallSite_answersTheDefLine() = runBlocking {
    val languageServer = baseSpaceLanguageServerPort(context, spaceRepository)!!
    try {
      val capabilities = languageServer.capabilities(BASE_SPACE)
      assertTrue(
        "pylsp must declare definitionProvider, or go-to-definition has nothing to ask",
        capabilities.definitionProvider,
      )

      val uri = "file:///home/jupydroid/definition-probe.py"
      languageServer.openDocument(
        BASE_SPACE,
        uri,
        "python",
        "def compute_total(values):\n    return sum(values)\n\ncompute_total([1, 2])\n",
      )

      // Character 4 of line 3 is on `compute_total` - the call site a caret sits inside.
      val locations = languageServer.definition(BASE_SPACE, uri, LanguagePosition(line = 3, character = 4))

      assertTrue("pylsp answered no locations for compute_total", locations.isNotEmpty())
      val target = locations.first()
      assertEquals("the definition must point back into this document", uri, target.uri)
      assertEquals(0, target.range.start.line)
      assertEquals("the name in `def compute_total` starts at character 4", 4, target.range.start.character)
      assertEquals("and ends at 17 - the probe's exact range", 17, target.range.end.character)
    } finally {
      languageServer.stopAll()
    }
  }

  /**
   * `textDocument/rangeFormatting` over a sloppily-spaced document makes the real
   * `pylsp` answer through autopep8, whose `pylsp_format_range` answers ONE whole-document
   * `TextEdit` even for a range ask
   * (the format-cell flow's `lsp.answer edits:1`). The cell-scoped slicing that makes a
   * whole-document edit safe for one cell is `NotebookVirtualDocument`'s job and its own
   * tests; what a scripted server cannot fake is autopep8 rewriting `x=1` to `x = 1` at all.
   */
  @Test(timeout = 120_000)
  fun rangeFormattingOnSloppySpacing_answersAutopep8sWholeDocumentEdit() = runBlocking {
    val languageServer = baseSpaceLanguageServerPort(context, spaceRepository)!!
    try {
      assertAutopep8RewritesSloppySpacing(languageServer)
    } finally {
      languageServer.stopAll()
    }
  }

  /** autopep8's whole-document answer carries the E225 fix for `x=1` and `y=2`. */
  private suspend fun assertAutopep8RewritesSloppySpacing(languageServer: LanguageServerPort) {
    val capabilities = languageServer.capabilities(BASE_SPACE)
    assertTrue(
      "pylsp must declare documentRangeFormattingProvider, or \"Format cell\" has nothing to call",
      capabilities.documentRangeFormattingProvider,
    )

    val uri = "file:///home/jupydroid/range-formatting-probe.py"
    languageServer.openDocument(BASE_SPACE, uri, "python", "x=1\ny=2\n")

    val edits = languageServer.rangeFormatting(
      BASE_SPACE,
      uri,
      LanguageRange(LanguagePosition(0, 0), LanguagePosition(1, 3)),
      IndentUnit.SPACES_4.formattingOptions(),
    )

    assertTrue("pylsp answered no edits for `x=1`", edits.isNotEmpty())
    assertTrue(
      "autopep8's answer must carry the E225 fix - got ${edits.map { it.newText.take(60) }}",
      edits.any { it.newText.contains("x = 1") && it.newText.contains("y = 2") },
    )
  }

  /**
   * `textDocument/rename` on a call site makes the real `pylsp` answer jedi's
   * `WorkspaceEdit` - the reply [LspSurfaceProbeTest] measured byte-for-byte:
   * `documentChanges` carrying ONE
   * whole-document `TextEdit` whose `newText` holds the new name at the `def` line and the
   * call site both. A scripted server can only pretend to rename; this is the rename.
   */
  @Test(timeout = 120_000)
  fun renameOnACallSite_answersTheWholeDocumentEdit() = runBlocking {
    val languageServer = baseSpaceLanguageServerPort(context, spaceRepository)!!
    try {
      assertPylspRenamesTheCallSite(languageServer)
    } finally {
      languageServer.stopAll()
    }
  }

  /** The one edit rename answers: the `def` line and the call site both carry the new name. */
  private suspend fun assertPylspRenamesTheCallSite(languageServer: LanguageServerPort) {
    val capabilities = languageServer.capabilities(BASE_SPACE)
    assertTrue("pylsp must declare renameProvider, or rename has nothing to call", capabilities.renameProvider)

    val uri = "file:///home/jupydroid/rename-probe.py"
    languageServer.openDocument(
      BASE_SPACE,
      uri,
      "python",
      "def compute_total(values):\n    return sum(values)\n\ncompute_total([1, 2])\n",
    )

    // Character 4 of line 3 is on `compute_total` - the call site a caret sits inside.
    val edit = languageServer.rename(BASE_SPACE, uri, LanguagePosition(line = 3, character = 4), "summed")

    // Flattened rather than `changes[uri]`: the reply's document uri is the server's own
    // quoting of the opened one, which only has to round-trip inside the same `file://`.
    val newTexts = edit.changes.values.flatten().map { it.newText }
    assertTrue("pylsp answered no edits for compute_total", newTexts.isNotEmpty())
    assertTrue(
      "the one edit must rename the def and the call site - got ${newTexts.map { it.take(60) }}",
      newTexts.any { it.contains("def summed") && it.contains("summed([1, 2])") },
    )
  }

  /** Lazy means lazy: a port never called leaves no process behind to stop. */
  @Test(timeout = 60_000)
  fun stopOnANeverStartedServerIsANoOp() = runBlocking {
    val languageServer = baseSpaceLanguageServerPort(context, spaceRepository)!!
    languageServer.stopAll()
  }

  /** No syscall was refused while the adapter ran a session - [LanguageServerDeviceTest]'s bar. */
  @Test(timeout = 120_000)
  fun nothingWasRefusedWhileTheAdapterRan() = runBlocking {
    // A line an earlier guest left; this run must not be blamed for it.
    File(baseDir, SIGSYS_LOG_PATH).appendText(STALE_REFUSAL)
    val mark = seccompLogMark(baseDir)
    val languageServer = baseSpaceLanguageServerPort(context, spaceRepository)!!
    try {
      assertPylspCompletesJoin(languageServer)
    } finally {
      languageServer.stopAll()
    }

    assertEquals(
      "seccomp refused a syscall outside the tolerated set while pylsp ran",
      emptyList<String>(),
      seccompRefusalsSince(baseDir, mark),
    )
  }

  private companion object {
    /** A refusal an earlier guest made; a run-scoped read must never return it. */
    const val STALE_REFUSAL = "SIGSYS seccomp-refused syscall=439 arch=0xc00000b7 at=0x770c05f894\n"
  }
}
