package com.jupydroid.callgraph

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Path

// A callable reference is an edge to the declaration it names: `entry` passes `::middle` to
// `consume`, so both the walk and the context pass must reach `middle` and the leaf behind it —
// not stop at an opaque site.
class CallableReferenceWalkTest {
  private val fixture =
    Path.of(
      requireNotNull(javaClass.getResource("/callables/CallableReference.kt")) {
        "callables/CallableReference.kt is not on the test classpath"
      }.toURI(),
    )

  private val session = CallGraphSession.over(listOf(fixture.parent))

  private val entry = EntryPoint(EntryPointFamily.RECOMPOSITION, "entry", fixture.toString(), 3)

  @Test
  fun aReferenceReachesTheDeclarationItNames() {
    val result = CallGraphWalk(session).walk(entry)
    val edges = result.edges
    val leaves = result.leaves
    val opaque = result.opaque

    assertTrue("the walk did not cross the ::middle reference: $edges", reached(edges, ":middle"))
    assertTrue("the leaf behind middle was not reached: $leaves", leaves.contains("leaf"))
    assertTrue("::middle stayed opaque: $opaque", noneMentions(opaque, "::middle"))
  }

  @Test
  fun aContextReachesTheDeclarationAReferenceNames() {
    val contexts = ContextWalk(session).contexts(listOf(entry))

    val expected = setOf(Confinement(AccessContext(ContextKind.MAIN, "recomposition"), emptySet()))
    assertEquals(expected, middleContext(contexts))
  }

  private fun reached(edges: List<CallEdge>, calleeSuffix: String): Boolean =
    edges.any { edge -> calleeOf(edge).endsWith(calleeSuffix) }

  private fun calleeOf(edge: CallEdge): String = edge.callee

  private fun noneMentions(opaque: List<OpaqueEdge>, text: String): Boolean =
    opaque.none { edge -> callTextOf(edge).contains(text) }

  private fun callTextOf(edge: OpaqueEdge): String = edge.callText

  private fun middleContext(contexts: Map<String, Set<Confinement>>): Set<Confinement>? {
    val nodes = contexts.entries
    val middle = nodes.firstOrNull { (node, _) -> node.endsWith(":middle") }
    return middle?.value
  }
}
