package com.jupydroid.callgraph

import java.nio.file.Files
import java.nio.file.Path
import kotlin.system.exitProcess

/** The report `--all` writes, under the module's gitignored `build/` — produced, never stored. */
private const val REPORT_PATH = "call-graph/build/reports/call-graph-walk.txt"

/** The report `--races` writes: one verdict per mutable site, produced, never stored. */
private const val RACE_REPORT_PATH = "call-graph/build/reports/call-graph-races.txt"

/**
 * The walker's measurement (ADR-0184): the entry-point census over the app's main sources, then one
 * entry point walked to its leaves — or every entry point with `--all`, which writes the
 * per-entry-point reachable sets to `call-graph/build/reports/call-graph-walk.txt`. `--races` runs
 * the race survey instead and writes one verdict per mutable site to
 * `call-graph/build/reports/call-graph-races.txt`. A measurement, not a gate — nothing in the build
 * fails on its output (`scripts/read_port_surface.py`'s convention).
 *
 * ```
 * scripts/gradlew-jbr :call-graph:walk --args "MainActivity.onCreate"
 * scripts/gradlew-jbr :call-graph:walk --args "--all"
 * scripts/gradlew-jbr :call-graph:walk --args "--races"
 * ```
 */
fun main(arguments: Array<String>) {
  val repoRoot = Path.of("").toAbsolutePath()
  val session = CallGraphSession.over(mainSourceRoots(repoRoot))
  val censusEntries = EntryPointCensus(session).entryPoints()
  printCensus(censusEntries)
  runRequestedWalk(repoRoot, session, censusEntries, arguments.firstOrNull())
  // The Analysis API's application environment keeps non-daemon threads alive, so a plain return
  // would leave the measurement JVM running forever and the Gradle task waiting on it.
  exitProcess(0)
}

private fun printCensus(entries: List<EntryPoint>) {
  println("entry points: ${entries.size}")
  EntryPointFamily.entries.forEach { family -> printFamily(entries, family) }
}

private fun runRequestedWalk(repoRoot: Path, session: CallGraphSession, entries: List<EntryPoint>, wanted: String?) {
  if (wanted == "--races") {
    surveyRaces(repoRoot, session)
    return
  }
  walkRequested(repoRoot, session, entries, wanted)
}

private fun walkRequested(repoRoot: Path, session: CallGraphSession, entries: List<EntryPoint>, wanted: String?) {
  val walk = CallGraphWalk(session)
  if (wanted == "--all") {
    walkEveryEntry(repoRoot, entries, walk)
    return
  }
  val target = entries.firstOrNull { entry -> matches(entry, wanted) }
  if (target == null) {
    println("no entry point matches ${wanted ?: "<none>"}; pass one, e.g. MainActivity.onCreate, --all or --races")
    return
  }
  printWalk(repoRoot, walk.walk(target))
}

private fun surveyRaces(repoRoot: Path, session: CallGraphSession) {
  val result = RaceSurvey(session).survey()
  val lines = RaceReport(repoRoot).lines(result)
  val reportPath = repoRoot.resolve(RACE_REPORT_PATH)
  Files.createDirectories(reportPath.parent)
  Files.write(reportPath, lines)
  println(lines.last())
  println("report: $reportPath")
}

private fun walkEveryEntry(repoRoot: Path, entries: List<EntryPoint>, walk: CallGraphWalk) {
  val results = entries.mapIndexed { index, entry -> walkOne(index, entries.size, entry, walk) }
  val report = WalkReport(repoRoot)
  val lines = report.lines(results)
  val reportPath = repoRoot.resolve(REPORT_PATH)
  Files.createDirectories(reportPath.parent)
  Files.write(reportPath, lines)
  println(lines.last())
  println("report: $reportPath")
}

private fun walkOne(index: Int, total: Int, entry: EntryPoint, walk: CallGraphWalk): WalkResult {
  println("${index + 1}/$total ${entry.family} ${entry.name}")
  return walk.walk(entry)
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
  val report = WalkReport(repoRoot)
  val lines = report.lines(listOf(result))
  lines.forEach { line -> println(line) }
}
