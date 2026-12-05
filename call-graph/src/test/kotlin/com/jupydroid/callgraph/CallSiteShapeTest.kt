package com.jupydroid.callgraph

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Path

// One predicate decides what a call site is: a call or a `::` reference. The census collects a
// file's sites with it and `WalkNodeShape.ownedSitesOf` files them per node, so both read the same
// shapes (ADR-0189).
class CallSiteShapeTest {
  private val fixture =
    Path.of(
      requireNotNull(javaClass.getResource("/callables/CallableReference.kt")) {
        "callables/CallableReference.kt is not on the test classpath"
      }.toURI(),
    )

  private val session = CallGraphSession.over(listOf(fixture.parent))

  @Test
  fun aCallAndAReferenceAreBothSites() {
    val ktFiles = session.ktFiles
    val file = ktFiles.single { ktFile -> ktFile.name == "CallableReference.kt" }

    val sites = CallSiteShape.sitesIn(file)
    val texts = sites.map { site -> site.text }

    assertEquals(setOf("consume(::middle)", "::middle", "block()", "leaf()"), texts.toSet())
  }
}
