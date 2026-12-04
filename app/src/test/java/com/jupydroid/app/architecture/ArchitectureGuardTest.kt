package com.jupydroid.app.architecture

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Enforces the Working Agreement (AGENTS.md, "Architecture"): the domain layer is pure Kotlin, the
 * document-and-language packages carry no `android.*`, and `architecture/building-blocks.md` §5.4's
 * dependency rules hold — the whole table, gated rather than grepped.
 */
class ArchitectureGuardTest {
  private val mainRoot = File("src/main/java/com/jupydroid/app")
  private val domainRoot = File("src/main/java/com/jupydroid/app/domain")
  private val uiRoot = File("src/main/java/com/jupydroid/app/ui")
  private val dataRoot = File("src/main/java/com/jupydroid/app/data")

  /**
   * The document-and-language row of `docs/architecture/building-blocks.md`: parsers and formats
   * that model documents and languages rather than this app's domain. AGENTS.md requires them free
   * of `android.*` **so that every test for them is a plain JVM test**, which was prose until this
   * test existed.
   *
   * The terminal is what would have broken it: `TerminalEmulator.java` imports
   * `android.util.Base64` on its OSC 52 path and `TerminalColors.java` imports
   * `android.graphics.Color`, and both are transcribed into `terminal/`. The list is §5.2's six
   * packages in §5.2's order, so the two read side by side — a gap between them is the drift
   * `GAP-006` (`docs/architecture.md` §11) measured when `glob/` sat covered by §5.2's produced
   * count but absent from this guard.
   */
  private val documentAndLanguageRoots =
    listOf("glob", "html", "import", "markdown", "syntax", "terminal")
      .map { File("src/main/java/com/jupydroid/app/$it") }

  /**
   * The real-adapter packages, as against `data.fake` — which is deliberately absent: a port-typed
   * parameter defaulting to `Fake*()` is the manual-DI mechanism (`architecture/building-blocks.md`
   * §5.6), not a violation. `GAP-006` (`docs/architecture.md` §11) measured the documented "ui
   * never imports data" as already false in exactly that way, so the gated rule is the one that
   * holds: `ui` names no *real* adapter.
   */
  private val realAdapterPrefixes =
    listOf(
      "com.jupydroid.app.data.asset",
      "com.jupydroid.app.data.disk",
      "com.jupydroid.app.data.http",
      "com.jupydroid.app.data.intent",
      "com.jupydroid.app.data.packagemanager",
      "com.jupydroid.app.data.space",
    )

  @Test
  fun domainLayer_hasSources_withZeroAndroidImports() {
    val sources = ktSourcesUnder(domainRoot)
    assertTrue("domain layer must contain Kotlin sources", sources.isNotEmpty())

    val offenders = androidImports(sources)
    assertTrue("domain must not import android.*: $offenders", offenders.isEmpty())
  }

  @Test
  fun documentAndLanguageModules_haveSources_withZeroAndroidImports() {
    for (root in documentAndLanguageRoots) {
      val sources = ktSourcesUnder(root)
      assertTrue("${root.name} must contain Kotlin sources", sources.isNotEmpty())

      val offenders = androidImports(sources)
      assertTrue("${root.name} must not import android.*: $offenders", offenders.isEmpty())
    }
  }

  @Test
  fun domainLayer_doesNotImportOtherLayers() {
    val sources = ktSourcesUnder(domainRoot)
    val forbidden = listOf(
      "com.jupydroid.app.data",
      "com.jupydroid.app.ui",
      "com.jupydroid.app.di",
    )

    val offenders = sources.mapNotNull { offendingImport(it, forbidden) }
    assertTrue("domain must not import other layers: $offenders", offenders.isEmpty())
  }

  @Test
  fun uiLayer_namesNoRealAdapterPackages() {
    val sources = ktSourcesUnder(uiRoot)
    assertTrue("ui layer must contain Kotlin sources", sources.isNotEmpty())

    val offenders = qualifiedRefs(sources, realAdapterPrefixes)
    assertTrue(
      "ui must not name a real adapter (data.fake is the DI default): $offenders",
      offenders.isEmpty(),
    )
  }

  /**
   * material3's `IconButton` draws its own ripple, so the keyboard-focus ring never reaches it;
   * `extension-api`'s `FocusRingIconButton` is the one that does, and a screen that reaches past it
   * brings back the plate at 1.14:1 on that control.
   */
  @Test
  fun uiLayer_callsNoMaterialIconButton() {
    val offenders = qualifiedRefs(ktSourcesUnder(uiRoot), listOf("material3.IconButton"))
    assertTrue(
      "ui must use extension.api.FocusRingIconButton, not material3's IconButton: $offenders",
      offenders.isEmpty(),
    )
  }

  /**
   * material3's `TextButton` is a `Surface(onClick)` that draws its own ripple, so the
   * keyboard-focus ring never reaches it; `extension-api`'s `FocusRingTextButton` is the one that does.
   */
  @Test
  fun uiLayer_callsNoMaterialTextButton() {
    val offenders = qualifiedRefs(ktSourcesUnder(uiRoot), listOf("material3.TextButton"))
    assertTrue(
      "ui must use extension.api.FocusRingTextButton, not material3's TextButton: $offenders",
      offenders.isEmpty(),
    )
  }

  /**
   * Compose's dialog window draws no background to inset, and M3's `AlertDialog` is `sizeIn(280dp, 560dp)`
   * with nothing outside it, so a dialog whose text wraps fills a phone edge to edge.
   * `extension.api.MarginedAlertDialog` keeps 24dp beside the surface; a screen that reaches past it loses that.
   */
  @Test
  fun uiLayer_callsNoMaterialAlertDialog() {
    val offenders = qualifiedRefs(ktSourcesUnder(uiRoot), listOf("material3.AlertDialog"))
    assertTrue(
      "ui must use extension.api.MarginedAlertDialog, not material3's AlertDialog: $offenders",
      offenders.isEmpty(),
    )
  }

  /**
   * material3's `DropdownMenuItem` calls `ripple()` itself, so the keyboard-focus ring never reaches
   * it; `extension-api`'s `FocusRingDropdownMenuItem` is the one that does.
   */
  @Test
  fun uiLayer_callsNoMaterialDropdownMenuItem() {
    val offenders = qualifiedRefs(ktSourcesUnder(uiRoot), listOf("material3.DropdownMenuItem"))
    assertTrue(
      "ui must use extension.api.FocusRingDropdownMenuItem, not material3's DropdownMenuItem: $offenders",
      offenders.isEmpty(),
    )
  }

  @Test
  fun dataLayer_namesNoUiOrDi() {
    val sources = ktSourcesUnder(dataRoot)
    assertTrue("data layer must contain Kotlin sources", sources.isNotEmpty())

    val offenders =
      qualifiedRefs(sources, listOf("com.jupydroid.app.ui", "com.jupydroid.app.di"))
    assertTrue("data must not name ui/di: $offenders", offenders.isEmpty())
  }

  /**
   * §5.4's composition-root rule: a real adapter is named only inside `data/` itself — adapters may
   * compose — and at the composition root: `di/` and `JupydroidApplication.kt`, the call site that
   * builds `AppContainer`.
   */
  @Test
  fun realAdapters_areNamedOnlyInsideDataOrTheCompositionRoot() {
    val outsiders = ktSourcesUnder(mainRoot).filterNot(::isAdapterOrCompositionRoot)
    val offenders = qualifiedRefs(outsiders, realAdapterPrefixes)
    assertTrue(
      "only data/, di/ and JupydroidApplication name real adapters: $offenders",
      offenders.isEmpty(),
    )
  }

  private fun ktSourcesUnder(root: File): List<File> {
    if (!root.exists()) return emptyList()
    val walked = root.walkTopDown()
    val kotlinSources = walked.filter { it.isFile && it.extension == "kt" }
    return kotlinSources.toList()
  }

  private fun androidImports(sources: List<File>): List<String> = sources.flatMap { source ->
    source.readLines()
      .map { it.trim() }
      .filter { it.startsWith("import android.") }
      .map { "${source.name}: $it" }
  }

  /** The first import line of [source] naming one of [forbidden], as a report line, or null. */
  private fun offendingImport(source: File, forbidden: List<String>): String? {
    val import = importLines(source).firstOrNull { line -> forbidden.any { line.startsWith("import $it") } }
    return import?.let { "${source.name}: $it" }
  }

  /** The `import` lines of [source], trimmed. */
  private fun importLines(source: File): List<String> {
    val lines = source.readLines()
    val trimmed = lines.map { it.trim() }
    return trimmed.filter { it.startsWith("import ") }
  }

  /**
   * Every non-comment line naming one of [prefixes] — imports *and* inline qualified uses, so an
   * `import`-only scan cannot be dodged by spelling the class out. KDoc links such as
   * `[com.jupydroid.app.di.AppContainer]` are citations, not dependencies, so comment lines are
   * skipped.
   */
  private fun qualifiedRefs(sources: List<File>, prefixes: List<String>): List<String> =
    sources.flatMap { qualifiedRefsIn(it, prefixes) }

  private fun qualifiedRefsIn(source: File, prefixes: List<String>): List<String> {
    val lines = source.readLines()
    return lines.mapIndexedNotNull { index, raw -> qualifiedReference(source, index, raw, prefixes) }
  }

  /** One line of [source] naming one of [prefixes], reported with where it sits, or null. */
  private fun qualifiedReference(source: File, index: Int, raw: String, prefixes: List<String>): String? {
    val line = raw.trim()
    val namesAPrefix = prefixes.any { line.contains(it) }
    if (isComment(line) || !namesAPrefix) return null
    return "${source.name}:${index + 1}: $line"
  }

  private fun isComment(line: String): Boolean = line.startsWith("//") || line.startsWith("*") || line.startsWith("/*")

  private fun isAdapterOrCompositionRoot(source: File): Boolean = source.path.contains("/data/") ||
    source.path.contains("/di/") ||
    source.name == "JupydroidApplication.kt"
}
