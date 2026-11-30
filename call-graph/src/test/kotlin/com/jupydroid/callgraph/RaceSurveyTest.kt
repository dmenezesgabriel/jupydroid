package com.jupydroid.callgraph

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Path

// The verdict predicate: what a site's access paths confine it to. `confinement/Confinement.kt`
// writes one class per verdict, so a verdict that stops being true changes this table.
class RaceSurveyTest {
  private val fixtures =
    Path.of(
      requireNotNull(javaClass.getResource("/confinement/Confinement.kt")) {
        "confinement/Confinement.kt is not on the test classpath"
      }.toURI(),
    ).parent

  private val session = CallGraphSession.over(listOf(fixtures))
  private val result = RaceSurvey(session).survey()

  @Test
  fun everySiteGetsItsVerdict() {
    val verdicts = result.verdicts
    val found = verdicts.map { row -> rowOf(row) }

    assertEquals(expected, found)
  }

  @Test
  fun aDispatcherConfinedSiteNamesItsDispatcher() {
    assertEquals(setOf(AccessContext(ContextKind.DISPATCHER, "Dispatchers.IO")), dispatchersOf("Scoped.open"))
  }

  @Test
  fun aParameterInjectedDispatcherResolvesToItsDefault() {
    assertEquals(setOf(AccessContext(ContextKind.DISPATCHER, "Dispatchers.IO")), dispatchersOf("Defaulted.stamps"))
  }

  @Test
  fun aMainConfinedSiteNamesTheScope() {
    assertEquals(setOf(AccessContext(ContextKind.MAIN, "viewModelScope")), dispatchersOf("ViewScoped.loaded"))
  }

  @Test
  fun aPlatformCallbackOnTheBinderIsAThread() {
    assertEquals(setOf(AccessContext(ContextKind.THREAD, "binder")), dispatchersOf("Agent.writes"))
  }

  @Test
  fun aLockedSiteCarriesItsLock() {
    assertEquals(setOf("mutex"), locksOf("LockedCounter.count"))
  }

  @Test
  fun aLockAcquisitionIsNotAnAccess() {
    assertEquals(2, verdictOf("SelfGuarded.entries").accesses)
  }

  @Test
  fun anUnconfinedSiteCarriesEveryPath() {
    val row = verdictOf("PipedFrames.frames")
    val paths = row.paths

    assertEquals(2, paths.size)
  }

  @Test
  fun mainReachedTwoWaysIsStillOneThread() {
    assertEquals(
      setOf(
        AccessContext(ContextKind.MAIN, "platform callback"),
        AccessContext(ContextKind.MAIN, "recomposition"),
      ),
      dispatchersOf("SharedScreen.title"),
    )
  }

  @Test
  fun everySiteNamedReferenceResolved() {
    assertEquals(emptyList<UnresolvedReference>(), result.unresolved)
  }

  private fun verdictOf(named: String): SiteVerdict {
    val verdicts = result.verdicts
    return verdicts.first { row -> siteNameOf(row) == named }
  }

  private fun siteNameOf(row: SiteVerdict): String {
    val site = row.site
    return site.name
  }

  private fun dispatchersOf(named: String): Set<AccessContext> {
    val row = verdictOf(named)
    val paths = row.paths
    val contexts = paths.mapNotNull { path -> path.dispatcher }
    return contexts.toSet()
  }

  private fun locksOf(named: String): Set<String> {
    val row = verdictOf(named)
    val paths = row.paths
    val held = paths.flatMap { path -> path.locks }
    return held.toSet()
  }

  private fun rowOf(row: SiteVerdict): VerdictRow = VerdictRow(siteNameOf(row), row.verdict)

  private data class VerdictRow(val site: String, val verdict: RaceVerdict)

  private val expected =
    listOf(
      VerdictRow("LockedCounter.count", RaceVerdict.LOCKED),
      VerdictRow("IoCache.items", RaceVerdict.DISPATCHER_CONFINED),
      VerdictRow("Defaulted.stamps", RaceVerdict.DISPATCHER_CONFINED),
      VerdictRow("Scoped.open", RaceVerdict.DISPATCHER_CONFINED),
      VerdictRow("ViewScoped.loaded", RaceVerdict.DISPATCHER_CONFINED),
      VerdictRow("PipedFrames.frames", RaceVerdict.UNCONFINED),
      VerdictRow("hits", RaceVerdict.UNCONFINED),
      VerdictRow("Tickable.ticks", RaceVerdict.DISPATCHER_CONFINED),
      VerdictRow("Agent.writes", RaceVerdict.DISPATCHER_CONFINED),
      VerdictRow("Synced.total", RaceVerdict.LOCKED),
      VerdictRow("SplitWrites.a", RaceVerdict.UNCONFINED),
      VerdictRow("Orphan.stray", RaceVerdict.INHERITED_UNRESOLVED),
      VerdictRow("SharedScreen.title", RaceVerdict.DISPATCHER_CONFINED),
      VerdictRow("TwoThreads.ticks2", RaceVerdict.UNCONFINED),
      VerdictRow("OneThread.seen", RaceVerdict.DISPATCHER_CONFINED),
      VerdictRow("Mixed.partial", RaceVerdict.INHERITED_UNRESOLVED),
      VerdictRow("SelfGuarded.entries", RaceVerdict.LOCKED),
      VerdictRow("SynchronizedFold.held", RaceVerdict.LOCKED),
      VerdictRow("SynchronizedFold.notes", RaceVerdict.LOCKED),
      VerdictRow("LaunchedUnderLock.leaked", RaceVerdict.UNCONFINED),
    )
}
