package com.jupydroid.callgraph

import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtLambdaExpression

/**
 * Which context each walk node runs on: the entry points' intrinsic contexts pushed down the same
 * call graph the walk crossed, so an access that states no context of its own inherits every one
 * that reaches it. Each family's entry starts in its own context — a platform callback on main or
 * its callback's thread (`CallbackContext`), a UI event and a recomposition on main, and a runtime
 * body where its invoker runs, which for a nested body is the enclosing body's context resolved by
 * a second pass.
 *
 * ```
 * ContextWalk(session).contexts(EntryPointCensus(session).entryPoints())
 *   .forEach { (node, contexts) -> println("$node <- $contexts") }
 * ```
 */
internal class ContextWalk(private val session: CallGraphSession) {
  private val roots = EntryPointRoots(session)
  private val shape = WalkNodeShape()
  private val classifier = ContextClassifier(session)
  private val callbacks = CallbackContext()
  private val targets = CallTargets(session)

  /** Every node the entries reach and the confinements it is reached under. */
  fun contexts(entries: List<EntryPoint>): Map<String, Set<Confinement>> {
    val contexts = mutableMapOf<String, MutableSet<Confinement>>()
    repeat(entries.size + 1) {
      val added = entries.fold(false) { changed, entry -> visit(entry, contexts) || changed }
      if (!added) return contexts
    }
    return contexts
  }

  private fun visit(entry: EntryPoint, out: MutableMap<String, MutableSet<Confinement>>): Boolean {
    val root = roots.rootOf(entry) ?: return false
    return walk(root, intrinsicOf(entry, root, out), out)
  }

  private fun walk(
    node: KtElement,
    confinements: Set<Confinement>,
    out: MutableMap<String, MutableSet<Confinement>>,
  ): Boolean {
    val nodeId = shape.nodeIdOf(node)
    val known = out.getOrPut(nodeId) { mutableSetOf() }
    val fresh = confinements - known
    if (fresh.isEmpty()) return false
    known += fresh
    val calls = shape.ownedCallsOf(node)
    var added = true
    calls.forEach { call -> added = propagate(call, confinements, out) || added }
    return added
  }

  private fun propagate(
    call: KtCallExpression,
    confinements: Set<Confinement>,
    out: MutableMap<String, MutableSet<Confinement>>,
  ): Boolean {
    val symbol = session.resolveCallee(call)
    val reached = targets.of(symbol)
    if (reached.isEmpty()) return false
    val evidence = classifier.evidenceWithin(call)
    val merged = confinements.map { context -> merge(evidence, context) }
    val confinementsInBody = merged.toSet()
    return reached.fold(false) { added, target -> walk(target, confinementsInBody, out) || added }
  }

  private fun intrinsicOf(entry: EntryPoint, root: KtElement, out: Map<String, Set<Confinement>>): Set<Confinement> {
    if (entry.family == EntryPointFamily.RUNTIME_BODY) return runtimeIntrinsic(root, out)
    return setOf(Confinement(platformContext(entry, root), emptySet()))
  }

  /** A runtime body runs where its invoker does; a body that states none takes the enclosing node's. */
  private fun runtimeIntrinsic(root: KtElement, out: Map<String, Set<Confinement>>): Set<Confinement> {
    val evidence = classifier.evidenceWithin(root)
    if (evidence.dispatcher != null) return setOf(evidence)
    val enclosing = enclosingContexts(root, out)
    val merged = enclosing.map { context -> merge(evidence, context) }
    val confinements = merged.toSet()
    return confinements.ifEmpty { setOf(evidence) }
  }

  private fun enclosingContexts(root: KtElement, out: Map<String, Set<Confinement>>): Set<Confinement> {
    val owner = enclosingOwner(root) ?: return emptySet()
    val nodeId = shape.nodeIdOf(owner)
    return out[nodeId].orEmpty()
  }

  private fun enclosingOwner(root: KtElement): KtElement? {
    val lambda = root as? KtLambdaExpression ?: return null
    return invokerOwner(lambda)
  }

  private fun invokerOwner(lambda: KtLambdaExpression): KtElement? {
    val invoker = RuntimeInvoker.invokerCallOf(lambda) ?: return null
    return shape.ownerOf(invoker)
  }

  private fun platformContext(entry: EntryPoint, root: KtElement): AccessContext = when (entry.family) {
    EntryPointFamily.PLATFORM_CALLBACK -> callbacks.of(root)
    EntryPointFamily.UI_EVENT -> AccessContext(ContextKind.MAIN, "ui event")
    EntryPointFamily.RECOMPOSITION -> AccessContext(ContextKind.MAIN, "recomposition")
    EntryPointFamily.RUNTIME_BODY -> AccessContext(ContextKind.MAIN, "runtime body")
  }
}
