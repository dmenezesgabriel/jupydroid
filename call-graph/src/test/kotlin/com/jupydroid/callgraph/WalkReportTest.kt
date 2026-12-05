package com.jupydroid.callgraph

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Path

// The produced output's shape: an entry block a grep can read back — header, nodes, edges, leaves,
// opaque — then a totals line (`cases/TwoCalls.kt`'s walk).
class WalkReportTest {
  private val fixture =
    Path.of(
      requireNotNull(javaClass.getResource("/cases/TwoCalls.kt")) {
        "cases/TwoCalls.kt is not on the test classpath"
      }.toURI(),
    )

  private val session = CallGraphSession.over(listOf(fixture.parent))

  private val lines: List<String> = reportLines()

  private fun reportLines(): List<String> {
    val entry = EntryPoint(EntryPointFamily.RECOMPOSITION, "entry", fixture.toString(), 3)
    val result = CallGraphWalk(session).walk(entry)
    val report = WalkReport(fixture.parent)
    return report.lines(listOf(result))
  }

  @Test
  fun theEntryLineNamesTheEntryAndItsCounts() {
    assertEquals("entry RECOMPOSITION entry TwoCalls.kt:3 edges=2 leaves=1 opaque=0", lines.first())
  }

  @Test
  fun everyVisitedNodeGetsANodeLine() {
    val nodeLines = lines.filter { line -> line.startsWith("  node ") }
    val first = nodeLines.first()

    assertEquals(3, nodeLines.size)
    assertTrue(first.endsWith("loops=0 loopCalls=0"))
  }

  @Test
  fun edgesLeavesAndSummaryAreGreppable() {
    val edgeLines = lines.filter { line -> line.startsWith("  edge ") }
    val last = edgeLines.last()

    assertEquals(2, edgeLines.size)
    assertTrue(last.endsWith(":leaf"))
    assertTrue(lines.contains("  leaf leaf"))
    assertEquals("summary walked=1 edges=2 leaves=1 opaque=0", lines.last())
  }
}
