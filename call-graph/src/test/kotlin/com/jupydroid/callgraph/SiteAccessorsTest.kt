package com.jupydroid.callgraph

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Path

// The accessor predicate: which references land on a site, whether each is a write, and which
// walk node owns it. `sites/MutableSites.kt` carries exactly six accesses across the kinds.
class SiteAccessorsTest {
  private val fixtures =
    Path.of(
      requireNotNull(javaClass.getResource("/sites/MutableSites.kt")) {
        "sites/MutableSites.kt is not on the test classpath"
      }.toURI(),
    ).parent

  private val session = CallGraphSession.over(listOf(fixtures))
  private val census = MutableSiteCensus(session)
  private val result = SiteAccessors(session, census).accesses()

  private val sites: List<MutableSite> = census.sites()
  private val accesses: List<SiteAccess> = result.accesses

  private fun site(named: String): MutableSite = sites.first { it.name == named }

  @Test
  fun everyAccessResolvesToItsSiteWithItsNode() {
    val found = accesses.map { access -> rowOf(access) }

    assertEquals(
      listOf(
        AccessRow("Holder.flow", false, 63, "Holder"),
        AccessRow("MutableStateFlow.value", false, 63, "Holder"),
        AccessRow("spawn.collected", true, 68, "<lambda>"),
        AccessRow("spawn.inlineSum", true, 74, "spawn"),
        AccessRow("spawn.readOnly", false, 77, "<lambda>"),
        AccessRow("spawn.localItems", false, 80, "<lambda>"),
      ),
      found,
    )
  }

  @Test
  fun everySiteNamedReferenceResolved() {
    assertEquals(emptyList<UnresolvedReference>(), result.unresolved)
  }

  @Test
  fun anAccessCarriesItsSite() {
    val flow = accesses.first { access -> isSite(access, "Holder.flow") }

    assertEquals(site("Holder.flow"), flow.site)
  }

  private fun isSite(access: SiteAccess, name: String): Boolean {
    val site = access.site
    return site.name == name
  }

  private fun rowOf(access: SiteAccess): AccessRow {
    val site = access.site
    val node = access.node
    return AccessRow(site.name, access.write, access.line, node.substringAfterLast(':'))
  }

  private data class AccessRow(val site: String, val write: Boolean, val line: Int, val node: String)
}
