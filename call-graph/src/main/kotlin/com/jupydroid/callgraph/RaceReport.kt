package com.jupydroid.callgraph

import java.nio.file.Path

/**
 * The race survey's produced output: one block per mutable site — its kind, name, location, how many
 * accesses it has, its verdict, and each confinement path seen — then every site-named reference the
 * front end could not resolve, then a totals line counting the verdicts. Pure text so the ledger's
 * produced commands can grep any of it back out.
 *
 * ```
 * Files.write(reportPath, RaceReport(repoRoot).lines(RaceSurvey(session).survey()))
 * ```
 */
class RaceReport(private val repoRoot: Path) {
  fun lines(result: SurveyResult): List<String> {
    val verdicts = result.verdicts
    val blocks = verdicts.flatMap { row -> siteLines(row) }
    val unresolved = result.unresolved
    val unresolvedLines = unresolved.map { reference -> unresolvedLine(reference) }
    return blocks + unresolvedLines + summaryLine(result)
  }

  private fun unresolvedLine(reference: UnresolvedReference): String {
    val location = relative(reference.path)
    val name = reference.name
    val line = reference.line
    return "unresolved $name $location:$line"
  }

  private fun siteLines(row: SiteVerdict): List<String> {
    val site = row.site
    val location = relative(site.path)
    val header =
      "site ${site.kind} ${site.name} $location:${site.line}" +
        " accesses=${row.accesses} verdict=${row.verdict}"
    val paths = row.paths
    return listOf(header) + paths.map { path -> pathLine(path) }
  }

  private fun pathLine(path: Confinement): String = "  path dispatcher=${dispatcherOf(path)} lock=${locksOf(path)}"

  private fun dispatcherOf(path: Confinement): String {
    val dispatcher = path.dispatcher ?: return "inherits"
    val kind = dispatcher.kind
    val detail = dispatcher.detail
    return "$kind:$detail"
  }

  private fun locksOf(path: Confinement): String {
    val locks = path.locks
    if (locks.isEmpty()) return "-"
    val sorted = locks.sorted()
    return sorted.joinToString(",")
  }

  private fun summaryLine(result: SurveyResult): String {
    val verdicts = result.verdicts
    val unresolved = result.unresolved
    val families = RaceVerdict.entries
    val counts = families.joinToString(" ") { verdict -> countOf(verdict, verdicts) }
    return "summary sites=${verdicts.size} $counts unresolved=${unresolved.size}"
  }

  private fun countOf(verdict: RaceVerdict, verdicts: List<SiteVerdict>): String {
    val count = verdicts.count { row -> row.verdict == verdict }
    val name = verdict.name
    return "${name.lowercase()}=$count"
  }

  private fun relative(path: String): String {
    val absolute = Path.of(path)
    val relativized = repoRoot.relativize(absolute)
    return relativized.toString()
  }
}
