package com.jupydroid.callgraph

import com.intellij.openapi.Disposable
import org.jetbrains.kotlin.analysis.api.analyze
import org.jetbrains.kotlin.analysis.api.components.resolveToCall
import org.jetbrains.kotlin.analysis.api.resolution.KaCallableMemberCall
import org.jetbrains.kotlin.analysis.api.resolution.calls
import org.jetbrains.kotlin.analysis.api.resolution.symbol
import org.jetbrains.kotlin.analysis.api.standalone.StandaloneAnalysisAPISession
import org.jetbrains.kotlin.analysis.api.standalone.StandaloneAnalysisAPISessionBuilder
import org.jetbrains.kotlin.analysis.api.symbols.KaCallableSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaSymbol
import org.jetbrains.kotlin.analysis.api.symbols.symbol
import org.jetbrains.kotlin.analysis.project.structure.builder.buildKtLibraryModule
import org.jetbrains.kotlin.analysis.project.structure.builder.buildKtSourceModule
import org.jetbrains.kotlin.idea.references.mainReference
import org.jetbrains.kotlin.platform.jvm.JvmPlatforms
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtCallableReferenceExpression
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtNamedFunction
import java.nio.file.Path

/**
 * A standalone Kotlin Analysis API session over one module's source roots, with a library module
 * beside it, so a call can be resolved to the declaration it names.
 *
 * The walk is only a measurement if its edges are resolved: a name match cannot tell
 * `gateway.execute(...)` from `session.execute(...)`
 * (`scripts/read_port_surface.py` records the wall). This session is that front end.
 *
 * ```
 * val session = CallGraphSession.over(listOf(Path.of("fixtures")))
 * session.ktFiles.flatMap { it.collectDescendantsOfType<KtCallExpression>() }
 *   .forEach { session.resolveCallsite(it) }
 * ```
 *
 * The session owns no resource to close: the Analysis API's application environment is one per
 * JVM and shared by every session, so a `close()` here would dispose a process-wide object and
 * poison the next session.
 */
class CallGraphSession private constructor(private val session: StandaloneAnalysisAPISession) {
  /** Every Kotlin file the session parsed, one per source root file. */
  val ktFiles: List<KtFile> = kotlinFilesOf(session)

  // A call site resolves to the same symbol for the session's whole life, and one session drives
  // every entry point's walk — so each site is resolved at most once.
  private val resolutions = mutableMapOf<KtElement, KaCallableSymbol?>()

  /**
   * The declaration a call site names — a call expression or a `::` callable reference — or `null`
   * when the front end cannot resolve it statically: a compiler-generated lambda, an unresolved
   * external type, an overload the front end rejects. Callers record the null as an opaque edge; it
   * is never silently dropped.
   *
   * ```
   * session.resolveCallsite(::middle)?.callableId      // a callable reference names middle
   * ```
   */
  fun resolveCallsite(element: KtElement): KaCallableSymbol? = resolutions.getOrPut(element) { resolveOnce(element) }

  private fun resolveOnce(element: KtElement): KaCallableSymbol? {
    val reference = element as? KtCallableReferenceExpression
    if (reference != null) return resolvedReference(reference)
    return (element as? KtCallExpression)?.let { call -> resolvedMemberCall(call) }
  }

  private fun resolvedMemberCall(call: KtCallExpression): KaCallableSymbol? = analyze(call) {
    val resolved = call.resolveToCall() ?: return@analyze null
    val calls = resolved.calls
    val memberCalls = calls.filterIsInstance<KaCallableMemberCall<*, *>>()
    val single = memberCalls.singleOrNull()
    single?.symbol
  }

  /**
   * A `::` reference names the declaration after it — a bound `model::runIt`, an unbound
   * `String::length`, a constructor `::Foo` — through the same front end. A property reference
   * resolves to its property symbol, which `WalkTarget` then reports as a leaf: it has no body.
   */
  private fun resolvedReference(reference: KtCallableReferenceExpression): KaCallableSymbol? = analyze(reference) {
    val name = reference.callableReference
    val mainReference = name.mainReference
    mainReference.resolveToSymbol() as? KaCallableSymbol
  }

  /**
   * The declaration a name reference resolves to, or `null` when it cannot be resolved — the
   * accessor side of the survey, where a `counter` in `counter += 1` must land on *the*
   * `counter` property, not a same-named one.
   */
  fun resolveReference(reference: KtNameReferenceExpression): KaSymbol? = analyze(reference) {
    val mainReference = reference.mainReference
    mainReference.resolveToSymbol()
  }

  /**
   * The declarations [function] overrides, transitively — an interface's member included when the
   * override reaches it through another override. This is the front end half of the implementation
   * index, which is how a call through one of our own interfaces reaches the code that actually runs.
   *
   * ```
   * session.overriddenFunctionsOf(boldRenderer.render).map { it.name }   // ["render"]
   * ```
   */
  fun overriddenFunctionsOf(function: KtNamedFunction): List<KtNamedFunction> = analyze(function) {
    val callable = function.symbol
    val overridden = callable.allOverriddenSymbols
    val declarations = overridden.mapNotNull { symbol -> symbol.psi as? KtNamedFunction }
    declarations.toList()
  }

  companion object {
    /** A session over [sourceRoots], with the Kotlin standard library as its one library module. */
    fun over(sourceRoots: List<Path>): CallGraphSession {
      // Never disposed: the Analysis API's application environment is one per JVM and every
      // session's project registers under this disposable, so disposing it would poison the next
      // session in the same process (measured: `IncorrectOperationException` on the second build).
      val projectDisposable = Disposable { }
      val builder = StandaloneAnalysisAPISessionBuilder(projectDisposable, false)
      builder.buildKtModuleProvider {
        platform = JvmPlatforms.defaultJvmPlatform
        val standardLibrary = buildKtLibraryModule {
          libraryName = "kotlin-stdlib"
          platform = JvmPlatforms.defaultJvmPlatform
          addBinaryRoot(standardLibraryJar())
        }
        val sourceModule = buildKtSourceModule {
          moduleName = "sources"
          platform = JvmPlatforms.defaultJvmPlatform
          addSourceRoots(sourceRoots)
          addRegularDependency(standardLibrary)
        }
        // `buildKtSourceModule` builds the module; the provider only collects what is added.
        addModule(sourceModule)
      }
      return CallGraphSession(builder.build())
    }

    private fun kotlinFilesOf(session: StandaloneAnalysisAPISession): List<KtFile> {
      val modulesWithFiles = session.modulesWithFiles
      val filesPerModule = modulesWithFiles.values
      val files = filesPerModule.flatten()
      return files.filterIsInstance<KtFile>()
    }

    private fun standardLibraryJar(): Path {
      val unitClass = Unit::class.java
      val protectionDomain = unitClass.protectionDomain
      val codeSource = protectionDomain.codeSource
      val location = codeSource.location
      val uri = location.toURI()
      return Path.of(uri)
    }
  }
}
