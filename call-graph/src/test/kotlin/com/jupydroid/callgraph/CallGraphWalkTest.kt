package com.jupydroid.callgraph

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Path

// The walk's end-to-end proof on the smallest shape: an entry point, a middle and a leaf. The
// assertions read the resolved graph, not the source text.
class CallGraphWalkTest {
  private val fixture =
    Path.of(
      requireNotNull(javaClass.getResource("/cases/TwoCalls.kt")) {
        "cases/TwoCalls.kt is not on the test classpath"
      }.toURI(),
    )

  private val session = CallGraphSession.over(listOf(fixture.parent))

  @Test
  fun aWalkCrossesEveryEdgeAndStopsAtTheLeaf() {
    val entry = EntryPoint(EntryPointFamily.RECOMPOSITION, "entry", fixture.toString(), 3)

    val walk = CallGraphWalk(session)
    val result = walk.walk(entry)

    val edges = result.edges
    assertEquals(2, edges.size)
    val leaves = result.leaves
    assertTrue("the leaf was not reached", leaves.contains("leaf"))
    assertEquals(emptyList<OpaqueEdge>(), result.opaque)
  }
}
