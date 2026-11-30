package com.jupydroid.callgraph

import java.nio.file.Files
import java.nio.file.Path
import kotlin.system.exitProcess

/** How many of a walk's edges, leaves and opaque calls the report prints. */
private const val REPORT_SAMPLE = 20

/**
 * The walker's measurement (ADR-0184): the entry-point census over the app's main sources, then one
 * entry point walked to its leaves. A measurement, not a gate — nothing in the build fails on its
 * output (`scripts/read_port_surface.py`'s convention).
 *
 * ```
 * scripts/gradlew-jbr :call-graph:walk --args "MainActivity.onCreate"
 * ```
 */
fun main(arguments: Array<String>) {
  val repoRoot = Path.of("").toAbsolutePath()
  val sourceRoots = mainSourceRoots(repoRoot)
  val session = CallGraphSession.over(sourceRoots)
  val censusEntries = EntryPointCensus(session).entryPoints()

  println("entry points: ${censusEntries.size}")
  EntryPointFamily.entries.forEach { family -> printFamily(censusEntries, family) }

  val wanted = arguments.firstOrNull()
  val target = censusEntries.firstOrNull { entry -> matches(entry, wanted) }
  if (target == null) {
    println("no entry point matches ${wanted ?: "<none>"}; pass one, e.g. MainActivity.onCreate")
    exitProcess(0)
  }
  val walk = CallGraphWalk(session)
  val result = walk.walk(target)
  printWalk(repoRoot, result)
  // The Analysis API's application environment keeps non-daemon threads alive, so a plain return
  // would leave the measurement JVM running forever and the Gradle task waiting on it.
  exitProcess(0)
}

private fun matches(entry: EntryPoint, wanted: String?): Boolean {
  if (wanted == null) return false
  val name = entry.name
  return name.contains(wanted)
}

private fun mainSourceRoots(repoRoot: Path): List<Path> {
  val roots =
    listOf(
      "app/src/main/java",
      "extension-api/src/main/java",
      "extensions/git/src/main/java",
      "extensions/ai/src/main/java",
    )
  val resolved = roots.map { root -> repoRoot.resolve(root) }
  return resolved.filter { root -> Files.isDirectory(root) }
}

private fun printFamily(censusEntries: List<EntryPoint>, family: EntryPointFamily) {
  val members = censusEntries.filter { entry -> entry.family == family }
  println("  ${family.name}: ${members.size}")
}

private fun printWalk(repoRoot: Path, result: WalkResult) {
  val entry = result.entryPoint
  val location = relative(repoRoot, entry.path)
  println("walk: ${entry.name} at $location:${entry.line}")
  val edges = result.edges
  val leaves = result.leaves
  val opaque = result.opaque
  println("edges: ${edges.size}, leaves: ${leaves.size}, opaque: ${opaque.size}")
  val sampledEdges = edges.take(REPORT_SAMPLE)
  sampledEdges.forEach { edge -> println("  edge ${edge.caller} -> ${edge.callee}") }
  val sampledLeaves = leaves.take(REPORT_SAMPLE)
  sampledLeaves.forEach { leaf -> println("  leaf $leaf") }
  val sampledOpaque = opaque.take(REPORT_SAMPLE)
  sampledOpaque.forEach { call -> printOpaque(repoRoot, call) }
}

private fun printOpaque(repoRoot: Path, opaque: OpaqueEdge) {
  val location = relative(repoRoot, opaque.path)
  println("  opaque ${opaque.callText} at $location:${opaque.line}")
}

private fun relative(repoRoot: Path, path: String): String {
  val absolute = Path.of(path)
  val relativized = repoRoot.relativize(absolute)
  return relativized.toString()
}
