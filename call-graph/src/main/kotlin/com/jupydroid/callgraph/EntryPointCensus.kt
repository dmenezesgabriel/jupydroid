package com.jupydroid.callgraph

/**
 * The deterministic census of entry points: every declaration a platform callback, a UI event, the
 * runtime or a recomposition starts at, produced by the same Kotlin front end the walk uses.
 *
 * Each family owns its predicate and is pinned by a fixture under
 * `call-graph/src/test/resources/cases/` — `EntryPoints.kt` writes all four down, positives and the
 * shapes they leave alone.
 *
 * ```
 * val census = EntryPointCensus(session)
 * census.entryPoints().forEach { println("${it.family} ${it.name} ${it.path}:${it.line}") }
 * ```
 */
class EntryPointCensus(private val session: CallGraphSession) {
  private val projectClassNames: Set<String> = SourceShape.classNamesDeclaredIn(session.ktFiles)

  private val families: List<FamilyCensus> =
    listOf(
      PlatformCallbackCensus(projectClassNames),
      UiEventCensus(session),
      RuntimeBodyCensus(),
      RecompositionCensus(),
    )

  /** Every entry point in the session's sources, ordered by path, then line, then family. */
  fun entryPoints(): List<EntryPoint> {
    val perFamily = families.flatMap { family -> family.entriesIn(session.ktFiles) }
    return perFamily.sortedWith(compareBy({ it.path }, { it.line }, { familyRank(it) }))
  }

  private fun familyRank(entry: EntryPoint): Int {
    val family = entry.family
    return family.ordinal
  }
}
