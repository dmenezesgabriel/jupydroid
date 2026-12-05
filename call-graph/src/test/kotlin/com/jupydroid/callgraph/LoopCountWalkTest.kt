package com.jupydroid.callgraph

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Path

// The per-node evidence the cost read needs: how many loops a visited node owns and how many of its
// calls sit inside them (`loops/`).
class LoopCountWalkTest {
  private val fixture =
    Path.of(
      requireNotNull(javaClass.getResource("/loops/Loops.kt")) {
        "loops/Loops.kt is not on the test classpath"
      }.toURI(),
    )

  private val session = CallGraphSession.over(listOf(fixture.parent))

  private val entries = EntryPointCensus(session).entryPoints()

  @Test
  fun aFunctionsOwnLoopCountsOnItsNode() {
    val entry = entries.first { entry -> entry.name == "poll" }

    val result = CallGraphWalk(session).walk(entry)
    val nodes = result.nodes

    val poll = nodeNamed(nodes, ":poll")
    assertEquals(1, poll.loops)
    assertEquals(2, poll.loopCalls)
  }

  @Test
  fun aLoopInsideARuntimeBodyCountsOnTheLambda() {
    val entry = entries.first { entry -> entry.name == "launch at outer" }

    val result = CallGraphWalk(session).walk(entry)
    val nodes = result.nodes

    val lambda = nodes.first()
    assertEquals(1, lambda.loops)
    assertEquals(2, lambda.loopCalls)
  }

  @Test
  fun theEnclosingEntryOwnsNoLoop() {
    val entry = entries.first { entry -> entry.name == "outer" }

    val result = CallGraphWalk(session).walk(entry)
    val nodes = result.nodes

    val outer = nodeNamed(nodes, ":outer")
    assertEquals(0, outer.loops)
    assertEquals(0, outer.loopCalls)
  }

  private fun nodeNamed(nodes: List<WalkNode>, suffix: String): WalkNode {
    val found = nodes.first { node -> hasSuffix(node, suffix) }
    return found
  }

  private fun hasSuffix(node: WalkNode, suffix: String): Boolean {
    val id = node.id
    return id.endsWith(suffix)
  }
}
