package com.jupydroid.callgraph

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Path

// A runtime-invoker lambda is an entry point of its own: its body is walked as a separate node, and
// its calls are not attributed to the declaration that spawned it (`runtime/RuntimeEntry.kt`).
class RuntimeBodyWalkTest {
  private val fixture =
    Path.of(
      requireNotNull(javaClass.getResource("/runtime/RuntimeEntry.kt")) {
        "runtime/RuntimeEntry.kt is not on the test classpath"
      }.toURI(),
    )

  private val session = CallGraphSession.over(listOf(fixture.parent))

  private val entries = EntryPointCensus(session).entryPoints()

  @Test
  fun aRuntimeBodyEntryWalksItsLambdaToTheLeaf() {
    val entry = entries.first { entry -> entry.family == EntryPointFamily.RUNTIME_BODY }

    val result = CallGraphWalk(session).walk(entry)
    val leaves = result.leaves

    assertTrue("the lambda body's call was not reached", leaves.contains("helper"))
  }

  @Test
  fun theRuntimeLambdasCallsAreNotAttributedToTheEnclosingEntry() {
    val entry = entries.first { entry -> entry.family == EntryPointFamily.RECOMPOSITION }

    val result = CallGraphWalk(session).walk(entry)
    val edges = result.edges
    val leaves = result.leaves

    val helperEdge = edges.any { edge -> calls(edge, "helper") }
    assertFalse("helper() inside launch { } leaked into outer's walk", helperEdge)
    assertFalse(leaves.contains("helper"))
  }

  private fun calls(edge: CallEdge, calleePart: String): Boolean {
    val callee = edge.callee
    return callee.contains(calleePart)
  }
}
