package com.jupydroid.callgraph

import org.jetbrains.kotlin.analysis.api.symbols.KaCallableSymbol
import org.jetbrains.kotlin.psi.KtElement

/** One resolved call site: [caller] names [callee] at a source location. */
data class CallEdge(val caller: String, val callee: String, val path: String, val line: Int)

/** A call site the front end could not resolve statically — recorded, never silently dropped. */
data class OpaqueEdge(val caller: String, val callText: String, val path: String, val line: Int)

/** A node the walk visited: its id, how many loops it owns, and how many of its sites sit inside them. */
data class WalkNode(val id: String, val loops: Int, val loopCalls: Int)

/**
 * The walk from one entry point to its leaves: every call and every `::` reference reachable
 * through our own declarations, the edges it crosses, the leaves it ends at, and the sites it could
 * not resolve.
 *
 * A walk node is one callable body — `WalkNodeShape` owns what counts as a boundary, which call
 * sites and loops a node owns, and what it is called; `EntryPointRoots` owns where each family's walk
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
  private val targets = CallTargets(session)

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
    val sites = shape.ownedSitesOf(node)
    val nodes = state.nodes
    nodes += shape.nodeInfo(node, nodeId, sites)
    if (sites.isEmpty()) {
      val leaves = state.leaves
      leaves += shape.leafLabel(node, nodeId)
      return
    }
    sites.forEach { site -> visitSite(site, nodeId, state) }
  }

  private fun visitSite(site: KtElement, callerId: String, state: WalkState) {
    val symbol = session.resolveCallsite(site)
    val reached = targets.of(symbol)
    if (reached.isEmpty()) {
      recordUnresolved(site, symbol, callerId, state)
      return
    }
    val location = callSiteOf(site)
    reached.forEach { target -> cross(target, callerId, location, state) }
  }

  private fun cross(target: KtElement, callerId: String, site: CallSite, state: WalkState) {
    val calleeId = shape.nodeIdOf(target)
    state.edges += CallEdge(callerId, calleeId, site.path, site.line)
    visit(target, state)
  }

  private fun recordUnresolved(site: KtElement, symbol: KaCallableSymbol?, callerId: String, state: WalkState) {
    val location = callSiteOf(site)
    val callableId = symbol?.callableId
    val calleeName = callableId?.toString()
    if (calleeName == null) {
      state.opaque += OpaqueEdge(callerId, site.text, location.path, location.line)
      return
    }
    state.leaves += calleeName
  }

  private fun callSiteOf(site: KtElement): CallSite {
    val path = SourceLocations.pathOf(site)
    val line = SourceLocations.lineOf(site)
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

/** What one walk found: the edges crossed, the leaves reached, the sites left unresolved, the nodes visited. */
data class WalkResult(
  val entryPoint: EntryPoint,
  val edges: List<CallEdge>,
  val leaves: List<String>,
  val opaque: List<OpaqueEdge>,
  val nodes: List<WalkNode>,
)
