package com.jupydroid.callgraph

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Path

// The produced output's shape: a site block a grep can read back — kind, name, location, accesses,
// verdict, and each confinement path — then a totals line (`confinement/Confinement.kt`'s survey).
class RaceReportTest {
  private val fixtures =
    Path.of(
      requireNotNull(javaClass.getResource("/confinement/Confinement.kt")) {
        "confinement/Confinement.kt is not on the test classpath"
      }.toURI(),
    ).parent

  private val session = CallGraphSession.over(listOf(fixtures))
  private val lines: List<String> = RaceReport(fixtures).lines(RaceSurvey(session).survey())

  @Test
  fun theSiteLineNamesTheKindTheSiteAndItsVerdict() {
    assertEquals("site VAR LockedCounter.count Confinement.kt:32 accesses=2 verdict=LOCKED", lines.first())
  }

  @Test
  fun aPathLineNamesItsDispatcherAndLock() {
    assertTrue(lines.contains("  path dispatcher=inherits lock=mutex"))
    assertTrue(lines.contains("  path dispatcher=DISPATCHER:Dispatchers.IO lock=-"))
  }

  @Test
  fun theSummaryCountsEveryVerdict() {
    assertEquals(
      "summary sites=16 confined=0 locked=2 dispatcher_confined=8 unconfined=4 inherited_unresolved=2 unresolved=0",
      lines.last(),
    )
  }
}
