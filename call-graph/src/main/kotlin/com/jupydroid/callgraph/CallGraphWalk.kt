package com.jupydroid.callgraph

import org.jetbrains.kotlin.analysis.api.symbols.KaCallableSymbol
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType

/** One resolved call: [caller] names [callee] at a source location. */
data class CallEdge(val caller: String, val callee: String, val path: String, val line: Int)

/** A call the front end could not resolve statically — recorded, never silently dropped. */
data class OpaqueEdge(val caller: String, val callText: String, val path: String, val line: Int)

/**
 * The walk from one entry point to its leaves: every call reachable through our own declarations,
 * the edges it crosses, the leaves it ends at, and the calls it could not resolve.
 *
 * ```
 * CallGraphWalk(session).walk(entryPoint).let { result ->
 *   println("${result.edges.size} edges, ${result.leaves.size} leaves, ${result.opaque.size} opaque")
 * }
 * ```
 */
class CallGraphWalk(private val session: CallGraphSession) {
  fun walk(entryPoint: EntryPoint): WalkResult {
    val root = declarationAt(entryPoint)
    if (root == null) return WalkResult(entryPoint, emptyList(), emptyList(), emptyList())
    val state = WalkState()
    visit(root, state)
    val leaves = state.leaves
    val distinctLeaves = leaves.distinct()
    val sortedLeaves = distinctLeaves.sorted()
    return WalkResult(entryPoint, state.edges, sortedLeaves, state.opaque)
  }

  private fun visit(function: KtNamedFunction, state: WalkState) {
    val callerId = declarationId(function)
    val visited = state.visited
    if (!visited.add(callerId)) return
    val calls = function.collectDescendantsOfType<KtCallExpression>()
    if (calls.isEmpty()) {
      state.leaves += function.name ?: callerId
      return
    }
    calls.forEach { call -> visitCall(call, callerId, state) }
  }

  private fun visitCall(call: KtCallExpression, callerId: String, state: WalkState) {
    val symbol = session.resolveCallee(call)
    val declaration = functionOf(symbol)
    if (declaration == null) {
      recordUnresolved(call, symbol, callerId, state)
      return
    }
    val site = callSiteOf(call)
    val calleeId = declarationId(declaration)
    state.edges += CallEdge(callerId, calleeId, site.path, site.line)
    visit(declaration, state)
  }

  private fun functionOf(symbol: KaCallableSymbol?): KtNamedFunction? {
    val element = symbol?.psi
    return element as? KtNamedFunction
  }

  private fun recordUnresolved(call: KtCallExpression, symbol: KaCallableSymbol?, callerId: String, state: WalkState) {
    val site = callSiteOf(call)
    val callableId = symbol?.callableId
    val calleeName = callableId?.toString()
    if (calleeName == null) {
      state.opaque += OpaqueEdge(callerId, call.text, site.path, site.line)
      return
    }
    state.leaves += calleeName
  }

  private fun declarationAt(entryPoint: EntryPoint): KtNamedFunction? {
    val files = session.ktFiles
    val functions = files.flatMap { file -> file.collectDescendantsOfType<KtNamedFunction>() }
    return functions.firstOrNull { function -> matches(function, entryPoint) }
  }

  private fun matches(function: KtNamedFunction, entryPoint: EntryPoint): Boolean {
    val path = SourceLocations.pathOf(function)
    val line = SourceLocations.lineOf(function)
    return path == entryPoint.path && line == entryPoint.line
  }

  private fun declarationId(function: KtNamedFunction): String {
    val path = SourceLocations.pathOf(function)
    val line = SourceLocations.lineOf(function)
    return "$path:$line:${function.name}"
  }

  private fun callSiteOf(call: KtCallExpression): CallSite {
    val path = SourceLocations.pathOf(call)
    val line = SourceLocations.lineOf(call)
    return CallSite(path, line)
  }

  private data class CallSite(val path: String, val line: Int)

  private class WalkState {
    val visited: MutableSet<String> = mutableSetOf()
    val edges: MutableList<CallEdge> = mutableListOf()
    val leaves: MutableList<String> = mutableListOf()
    val opaque: MutableList<OpaqueEdge> = mutableListOf()
  }
}

/** What one walk found: the edges crossed, the leaves reached and the calls left unresolved. */
data class WalkResult(
  val entryPoint: EntryPoint,
  val edges: List<CallEdge>,
  val leaves: List<String>,
  val opaque: List<OpaqueEdge>,
)
