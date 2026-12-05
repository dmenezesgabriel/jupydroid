package com.jupydroid.callgraph

import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Path

// Only runtime-invoker lambdas split off as their own node: an ordinary lambda's callee invokes it
// synchronously, so its calls stay on the enclosing declaration's path (`ordinary/`).
class OrdinaryLambdaWalkTest {
  private val fixture =
    Path.of(
      requireNotNull(javaClass.getResource("/ordinary/OrdinaryLambda.kt")) {
        "ordinary/OrdinaryLambda.kt is not on the test classpath"
      }.toURI(),
    )

  private val session = CallGraphSession.over(listOf(fixture.parent))

  @Test
  fun anOrdinaryLambdasCallsAreAttributedToTheEnclosingDeclaration() {
    val entries = EntryPointCensus(session).entryPoints()
    val entry = entries.first { entry -> entry.family == EntryPointFamily.RECOMPOSITION }

    val result = CallGraphWalk(session).walk(entry)
    val edges = result.edges

    val helperEdge = edges.any { edge -> reaches(edge, ":outer", "helper") }
    assertTrue("helper() inside each { } should stay on outer's path", helperEdge)
  }

  private fun reaches(edge: CallEdge, callerSuffix: String, calleePart: String): Boolean {
    val caller = edge.caller
    val callee = edge.callee
    return caller.endsWith(callerSuffix) && callee.contains(calleePart)
  }
}
