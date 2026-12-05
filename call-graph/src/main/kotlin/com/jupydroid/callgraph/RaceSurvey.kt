package com.jupydroid.callgraph

/**
 * The race survey: every mutable site, every access of it, and the contexts those accesses run on,
 * joined into one verdict per site — the measurement open decision 5 asks for, "every mutable site
 * reachable from more than one dispatcher or thread, and what (if anything) confines it".
 *
 * A site's verdict reads its access paths, each the access's own evidence laid over the contexts
 * the walk propagated to its node: every path shares one lock → [RaceVerdict.LOCKED]; the paths
 * name two locks → [RaceVerdict.UNCONFINED] (two locks are not mutual exclusion); two threads or
 * dispatchers → [RaceVerdict.UNCONFINED]; one → [RaceVerdict.DISPATCHER_CONFINED] — whose
 * dispatcher detail says whether it is main (one thread) or a pool; one path whose context cannot
 * be determined → [RaceVerdict.INHERITED_UNRESOLVED], never a guess in the confined direction.
 * Kinds confined by construction — flows, channels, atomics, concurrent collections, Compose state —
 * are [RaceVerdict.CONFINED] before their accesses are read.
 *
 * ```
 * RaceSurvey(session).survey().verdicts.filter { it.verdict == RaceVerdict.UNCONFINED }
 *   .forEach { println("${it.site.name} ${it.paths}") }
 * ```
 */
class RaceSurvey(private val session: CallGraphSession) {
  private val census = MutableSiteCensus(session)

  fun survey(): SurveyResult {
    val accessResult = SiteAccessors(session, census).accesses()
    val entries = EntryPointCensus(session).entryPoints()
    val nodes = ContextWalk(session).contexts(entries)
    val sites = census.sites()
    val verdicts = sites.map { site -> verdictOf(site, accessResult.accesses, nodes) }
    return SurveyResult(verdicts, accessResult.unresolved)
  }

  private fun verdictOf(
    site: MutableSite,
    accesses: List<SiteAccess>,
    nodes: Map<String, Set<Confinement>>,
  ): SiteVerdict {
    val touches = accesses.filter { access -> access.site == site }
    val paths = touches.flatMap { access -> pathsOf(access, nodes) }
    return SiteVerdict(site, classify(site, paths), paths, touches.size)
  }

  private fun classify(site: MutableSite, paths: List<Confinement>): RaceVerdict {
    if (site.kind in confinedByConstruction) return RaceVerdict.CONFINED
    return pathVerdict(paths)
  }

  private fun pathVerdict(paths: List<Confinement>): RaceVerdict {
    if (paths.isEmpty()) return RaceVerdict.INHERITED_UNRESOLVED
    return lockVerdict(paths)
  }

  private fun lockVerdict(paths: List<Confinement>): RaceVerdict {
    val held = paths.map { path -> path.locks }
    val shared = held.reduce { locks, other -> locks intersect other }
    if (shared.isNotEmpty()) return RaceVerdict.LOCKED
    return lockSpreadVerdict(paths)
  }

  private fun lockSpreadVerdict(paths: List<Confinement>): RaceVerdict {
    val locks = paths.flatMap { path -> path.locks }
    val distinct = locks.toSet()
    if (distinct.size > 1) return RaceVerdict.UNCONFINED
    return dispatcherVerdict(paths)
  }

  private fun dispatcherVerdict(paths: List<Confinement>): RaceVerdict {
    val named = paths.mapNotNull { path -> path.dispatcher }
    if (named.size < paths.size) return RaceVerdict.INHERITED_UNRESOLVED
    val keys = named.map { context -> threadKey(context) }
    val distinct = keys.distinct()
    val single = distinct.singleOrNull()
    return single?.let { RaceVerdict.DISPATCHER_CONFINED } ?: RaceVerdict.UNCONFINED
  }

  /**
   * What a context compares by: main is one thread however it was reached, a dispatcher is one pool
   * however it was named, and a raw thread is its own body — two `thread {}` bodies are two threads.
   */
  private fun threadKey(context: AccessContext): String {
    if (context.kind == ContextKind.MAIN) return "MAIN"
    val kind = context.kind
    val detail = context.detail
    return "$kind:$detail"
  }

  /** The paths one access runs on: its own evidence over each context its node inherited. */
  private fun pathsOf(access: SiteAccess, nodes: Map<String, Set<Confinement>>): List<Confinement> {
    val inherited = nodes[access.node] ?: return listOf(access.confinement)
    return inherited.map { context -> merge(access.confinement, context) }
  }

  private val confinedByConstruction =
    setOf(
      MutableSiteKind.STATE_FLOW,
      MutableSiteKind.SHARED_FLOW,
      MutableSiteKind.CHANNEL,
      MutableSiteKind.ATOMIC,
      MutableSiteKind.CONCURRENT,
      MutableSiteKind.COMPOSE_STATE,
    )
}
