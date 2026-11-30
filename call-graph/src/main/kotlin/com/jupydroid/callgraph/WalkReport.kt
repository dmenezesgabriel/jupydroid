package com.jupydroid.callgraph

import java.nio.file.Path

/**
 * The walk's produced output: one block per entry point — a summary line, the nodes visited, the
 * edges crossed, the leaves reached, the calls left unresolved — then a totals line. Pure text so
 * the ledger's produced commands can grep any of it back out (`parity-ledger.md`'s convention).
 *
 * ```
 * Files.write(reportPath, WalkReport(repoRoot).lines(results))
 * ```
 */
class WalkReport(private val repoRoot: Path) {
  fun lines(results: List<WalkResult>): List<String> {
    val blocks = results.flatMap { result -> entryLines(result) }
    return blocks + summaryLine(results)
  }

  private fun entryLines(result: WalkResult): List<String> {
    val entry = result.entryPoint
    val edges = result.edges
    val leaves = result.leaves
    val opaque = result.opaque
    val location = relative(entry.path)
    val header =
      "entry ${entry.family} ${entry.name} $location:${entry.line}" +
        " edges=${edges.size} leaves=${leaves.size} opaque=${opaque.size}"
    val visitedNodes = result.nodes
    val nodes = visitedNodes.map { node -> nodeLine(node) }
    val edgeLines = edges.map { edge -> edgeLine(edge) }
    val leafLines = leaves.map { leaf -> "  leaf $leaf" }
    val opaqueLines = opaque.map { call -> opaqueLine(call) }
    return listOf(header) + nodes + edgeLines + leafLines + opaqueLines
  }

  private fun nodeLine(node: WalkNode): String = "  node ${node.id} loops=${node.loops} loopCalls=${node.loopCalls}"

  private fun edgeLine(edge: CallEdge): String = "  edge ${edge.caller} -> ${edge.callee}"

  private fun opaqueLine(opaque: OpaqueEdge): String {
    val location = relative(opaque.path)
    return "  opaque ${opaque.caller} ${opaque.callText} at $location:${opaque.line}"
  }

  private fun summaryLine(results: List<WalkResult>): String {
    val edges = results.flatMap { result -> result.edges }
    val leaves = results.flatMap { result -> result.leaves }
    val opaque = results.flatMap { result -> result.opaque }
    return "summary walked=${results.size} edges=${edges.size} leaves=${leaves.size} opaque=${opaque.size}"
  }

  private fun relative(path: String): String {
    val absolute = Path.of(path)
    val relativized = repoRoot.relativize(absolute)
    return relativized.toString()
  }
}
