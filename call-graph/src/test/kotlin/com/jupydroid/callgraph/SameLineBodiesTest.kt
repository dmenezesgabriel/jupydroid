package com.jupydroid.callgraph

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Path

// `launch { a() }; collect { b() }` on one line produces two entries at the same path:line — the
// invoker name in the entry name resolves each to its own lambda (`pair/`).
class SameLineBodiesTest {
  private val fixture =
    Path.of(
      requireNotNull(javaClass.getResource("/pair/TwoBodies.kt")) {
        "pair/TwoBodies.kt is not on the test classpath"
      }.toURI(),
    )

  private val session = CallGraphSession.over(listOf(fixture.parent))

  private val entries = EntryPointCensus(session).entryPoints()

  @Test
  fun theLaunchEntryWalksItsOwnLambda() {
    val entry = entries.first { entry -> entry.name == "launch at outer" }

    val result = CallGraphWalk(session).walk(entry)
    val leaves = result.leaves

    assertTrue(leaves.contains("a"))
    assertFalse(leaves.contains("b"))
  }

  @Test
  fun theCollectEntryWalksItsOwnLambda() {
    val entry = entries.first { entry -> entry.name == "collect at outer" }

    val result = CallGraphWalk(session).walk(entry)
    val leaves = result.leaves

    assertTrue(leaves.contains("b"))
    assertFalse(leaves.contains("a"))
  }
}
