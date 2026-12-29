package com.jupydroid.app.syntax

import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.management.ManagementFactory

/**
 * Highlighting a large cell must not get slower than its size per span it contains.
 *
 * The line-magic scanner asks whether each character it walks lies inside a STRING or COMMENT
 * span. Walking every span per character (`masked.any`) made a 300-line cell full of one string
 * and one comment per line quadratic, which the tablet measured as 2480 ms CPU for ten keys
 * against 890 ms for the same-sized plain cell.
 *
 * Bounded in this thread's **CPU** time, never wall time: a wall-clock bound measures the shared
 * host, not this scan (see `StreamFoldTest.aRunawayPrintFoldsInLinearTime`).
 */
class IPythonSyntaxScanTest {
  @Test
  fun aCellFullOfStringsAndCommentsHighlightsWithinItsCpuBudget() {
    val threads = ManagementFactory.getThreadMXBean()
    repeat(WARMUP_RUNS) { IPythonSyntax().spansOf(stringsAndCommentsCell(SHORT_LINES)) }

    val before = threads.currentThreadCpuTime
    val spans = IPythonSyntax().spansOf(stringsAndCommentsCell(LINES))
    val spentMs = (threads.currentThreadCpuTime - before) / NANOS_PER_MS

    assertTrue(spans.isNotEmpty())
    assertTrue(
      "scanning $LINES lines of strings and comments took $spentMs ms of CPU; expected under $CPU_BOUND_MS ms",
      spentMs < CPU_BOUND_MS,
    )
  }

  private fun stringsAndCommentsCell(lines: Int): String = (0 until lines).joinToString("") { index ->
    val number = index.toString()
    val padded = number.padStart(4, '0')
    "text_$padded = \"value $padded string literal\"  # comment $padded\n"
  }

  private companion object {
    const val LINES = 8_000
    const val SHORT_LINES = 20
    const val WARMUP_RUNS = 3
    const val CPU_BOUND_MS = 1_000L
    const val NANOS_PER_MS = 1_000_000L
  }
}
