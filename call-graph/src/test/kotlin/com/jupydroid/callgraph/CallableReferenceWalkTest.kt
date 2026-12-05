package com.jupydroid.callgraph

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Path

// A callable reference is an edge to the declaration it names: `entry` passes `::middle` to
// `consume`, so both the walk and the context pass must reach `middle` and the leaf behind it —
// not stop at an opaque site. The same predicate's other two clauses are pinned beside it: an
// unresolved reference is an opaque edge, and a property reference is a leaf.
class CallableReferenceWalkTest {
  private val fixture = resource("/callables/CallableReference.kt")
  private val propertyFixture = resource("/callables/PropertyReference.kt")
  private val unresolvedFixture = resource("/callables/UnresolvedReference.kt")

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

  @Test
  fun aPropertyReferenceIsALeaf() {
    val entryPoint = EntryPoint(EntryPointFamily.RECOMPOSITION, "entryProperty", propertyFixture.toString(), 3)

    val result = CallGraphWalk(session).walk(entryPoint)
    val leaves = result.leaves
    val edges = result.edges
    val opaque = result.opaque

    assertTrue("the property was not a leaf: $leaves", leaves.any { leaf -> leaf.endsWith("middleProperty") })
    assertEquals("the property became an edge: $edges", emptyList<CallEdge>(), edges)
    assertEquals("the property stayed opaque: $opaque", emptyList<OpaqueEdge>(), opaque)
  }

  @Test
  fun anUnresolvedReferenceIsRecordedOpaque() {
    val entryPoint = EntryPoint(EntryPointFamily.RECOMPOSITION, "entryUnresolved", unresolvedFixture.toString(), 3)

    val result = CallGraphWalk(session).walk(entryPoint)
    val opaque = result.opaque
    val edges = result.edges
    val leaves = result.leaves

    val recorded = opaque.any { edge -> edge.callText == "::absentMiddle" }
    val becameEdge = edges.any { edge -> calleeOf(edge).contains("absentMiddle") }
    assertTrue("::absentMiddle was not recorded opaque: $opaque", recorded)
    assertTrue("::absentMiddle became an edge: $edges", !becameEdge)
    assertTrue("::absentMiddle became a leaf: $leaves", leaves.none { leaf -> leaf.contains("absentMiddle") })
  }

  private fun resource(name: String): Path {
    val url =
      requireNotNull(javaClass.getResource(name)) {
        "$name is not on the test classpath"
      }
    return Path.of(url.toURI())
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
