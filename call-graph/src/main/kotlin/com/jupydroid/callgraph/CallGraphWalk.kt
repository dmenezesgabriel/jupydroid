package com.jupydroid.callgraph

import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.analysis.api.symbols.KaCallableSymbol
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtConstructor
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtNamedFunction

/** One resolved call: [caller] names [callee] at a source location. */
data class CallEdge(val caller: String, val callee: String, val path: String, val line: Int)

/** A call the front end could not resolve statically — recorded, never silently dropped. */
data class OpaqueEdge(val caller: String, val callText: String, val path: String, val line: Int)

/** A node the walk visited: its id, how many loops it owns, and how many of its calls sit inside them. */
data class WalkNode(val id: String, val loops: Int, val loopCalls: Int)

/**
 * The walk from one entry point to its leaves: every call reachable through our own declarations,
 * the edges it crosses, the leaves it ends at, and the calls it could not resolve.
 *
 * A walk node is one callable body — `WalkNodeShape` owns what counts as a boundary, which calls
 * and loops a node owns, and what it is called; `EntryPointRoots` owns where each family's walk
 * starts. A `launch { work() }` body's calls are charged to the lambda — the runtime invokes it —
 * never to the declaration that spawned it.
 *
 * ```
 * CallGraphWalk(session).walk(entryPoint).let { result ->
 *   println("${result.edges.size} edges, ${result.leaves.size} leaves, ${result.opaque.size} opaque")
 * }
 * ```
 */
class CallGraphWalk(private val session: CallGraphSession) {
  private val roots = EntryPointRoots(session)
  private val shape = WalkNodeShape()

  fun walk(entryPoint: EntryPoint): WalkResult {
    val root = roots.rootOf(entryPoint)
    if (root == null) return WalkResult(entryPoint, emptyList(), emptyList(), emptyList(), emptyList())
    val state = WalkState()
    visit(root, state)
    val leaves = state.leaves
    val distinctLeaves = leaves.distinct()
    val sortedLeaves = distinctLeaves.sorted()
    return WalkResult(entryPoint, state.edges, sortedLeaves, state.opaque, state.nodes)
  }

  private fun visit(node: KtElement, state: WalkState) {
    val nodeId = shape.nodeIdOf(node)
    val visited = state.visited
    if (!visited.add(nodeId)) return
    val calls = shape.ownedCallsOf(node)
    val nodes = state.nodes
    nodes += shape.nodeInfo(node, nodeId, calls)
    if (calls.isEmpty()) {
      val leaves = state.leaves
      leaves += shape.leafLabel(node, nodeId)
      return
    }
    calls.forEach { call -> visitCall(call, nodeId, state) }
  }

  private fun visitCall(call: KtCallExpression, callerId: String, state: WalkState) {
    val symbol = session.resolveCallee(call)
    val target = targetOf(symbol)
    if (target == null) {
      recordUnresolved(call, symbol, callerId, state)
      return
    }
    val site = callSiteOf(call)
    val calleeId = shape.nodeIdOf(target)
    state.edges += CallEdge(callerId, calleeId, site.path, site.line)
    visit(target, state)
  }

  /** The walkable node a resolved callee is: our function, our class, or a constructor's class. */
  private fun targetOf(symbol: KaCallableSymbol?): KtElement? {
    val element = symbol?.psi
    if (element is KtNamedFunction || element is KtClassOrObject) return element
    val constructor = element as? KtConstructor<*>
    return constructor?.let { owner -> PsiTreeUtil.getParentOfType(owner, KtClassOrObject::class.java) }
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
    val nodes: MutableList<WalkNode> = mutableListOf()
  }
}

/** What one walk found: the edges crossed, the leaves reached, the calls left unresolved, the nodes visited. */
data class WalkResult(
  val entryPoint: EntryPoint,
  val edges: List<CallEdge>,
  val leaves: List<String>,
  val opaque: List<OpaqueEdge>,
  val nodes: List<WalkNode>,
)
