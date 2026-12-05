package com.jupydroid.callgraph

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Path

// The mutable-site predicate, written down: `sites/MutableSites.kt` declares one positive per
// kind and the shapes each leaves alone. Every assertion names a line of the fixture.
class MutableSiteCensusTest {
  private val fixtures =
    Path.of(
      requireNotNull(javaClass.getResource("/sites/MutableSites.kt")) {
        "sites/MutableSites.kt is not on the test classpath"
      }.toURI(),
    ).parent

  private val census = MutableSiteCensus(CallGraphSession.over(listOf(fixtures)))

  private val sites: List<MutableSite> = census.sites()

  private val fixturePath: String = firstPath()

  private val expected =
    listOf(
      MutableSite(MutableSiteKind.VAR, "MutableStateFlow.value", fixturePath, 6),
      MutableSite(MutableSiteKind.VAR, "AtomicBoolean.value", fixturePath, 12),
      MutableSite(MutableSiteKind.VAR, "AtomicLong.value", fixturePath, 14),
      MutableSite(MutableSiteKind.VAR, "MutableState.value", fixturePath, 18),
      MutableSite(MutableSiteKind.VAR, "global", fixturePath, 34),
      MutableSite(MutableSiteKind.VAR, "Shared.refCount", fixturePath, 37),
      MutableSite(MutableSiteKind.VAR, "WithParam.sized", fixturePath, 40),
      MutableSite(MutableSiteKind.COLLECTION, "WithParam.items", fixturePath, 40),
      MutableSite(MutableSiteKind.VAR, "Holder.counter", fixturePath, 43),
      MutableSite(MutableSiteKind.VAR, "Holder.hidden", fixturePath, 44),
      MutableSite(MutableSiteKind.VAR, "Holder.late", fixturePath, 45),
      MutableSite(MutableSiteKind.VAR, "Holder.published", fixturePath, 47, volatile = true),
      MutableSite(MutableSiteKind.STATE_FLOW, "Holder.backing", fixturePath, 48),
      MutableSite(MutableSiteKind.STATE_FLOW, "Holder.flow", fixturePath, 49),
      MutableSite(MutableSiteKind.SHARED_FLOW, "Holder.events", fixturePath, 50),
      MutableSite(MutableSiteKind.CHANNEL, "Holder.inbox", fixturePath, 51),
      MutableSite(MutableSiteKind.ATOMIC, "Holder.open", fixturePath, 52),
      MutableSite(MutableSiteKind.ATOMIC, "Holder.ticking", fixturePath, 53),
      MutableSite(MutableSiteKind.COLLECTION, "Holder.items", fixturePath, 54),
      MutableSite(MutableSiteKind.COLLECTION, "Holder.lookup", fixturePath, 55),
      MutableSite(MutableSiteKind.COLLECTION, "Holder.queue", fixturePath, 56),
      MutableSite(MutableSiteKind.CONCURRENT, "Holder.index", fixturePath, 57),
      MutableSite(MutableSiteKind.COMPOSE_STATE, "Holder.pane", fixturePath, 58),
      MutableSite(MutableSiteKind.COMPOSE_STATE, "Holder.names", fixturePath, 59),
      MutableSite(MutableSiteKind.VAR, "Holder.watched", fixturePath, 60),
      MutableSite(MutableSiteKind.CAPTURED_LOCAL, "spawn.collected", fixturePath, 67, captured = true),
      MutableSite(MutableSiteKind.CAPTURED_LOCAL, "spawn.inlineSum", fixturePath, 73, captured = true),
      MutableSite(MutableSiteKind.CAPTURED_LOCAL, "spawn.readOnly", fixturePath, 76, captured = true),
      MutableSite(MutableSiteKind.COLLECTION, "spawn.localItems", fixturePath, 79, captured = true),
    )

  private fun firstPath(): String {
    val first = sites.first()
    return first.path
  }

  @Test
  fun theFixtureYieldsExactlyItsDeclaredSites() {
    assertEquals(expected, sites)
  }

  @Test
  fun aLocalVarThatNeverLeavesItsFunctionIsNotASite() {
    val names = sites.map { it.name }

    assertEquals(false, names.contains("spawn.untouched"))
  }

  @Test
  fun anImmutableValIsNotASite() {
    val names = sites.map { it.name }

    assertEquals(false, names.contains("Holder.fixed"))
    assertEquals(false, names.contains("Holder.answer"))
    assertEquals(false, names.contains("Holder.view"))
  }
}
