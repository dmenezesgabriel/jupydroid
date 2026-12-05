package com.jupydroid.detekt

import dev.detekt.api.Config
import dev.detekt.api.Finding
import dev.detekt.test.utils.compileContentForTest
import org.jetbrains.kotlin.config.LanguageVersionSettingsImpl
import org.junit.Assert.assertEquals
import org.junit.Test

class NoElseTest {
  private val fixture =
    requireNotNull(javaClass.getResource("/cases/ElseBranches.kt")) {
      "cases/ElseBranches.kt is not on the test classpath"
    }.readText()

  private fun findings(code: String): List<Finding> =
    NoElse(Config.empty).visitFile(compileContentForTest(code), LanguageVersionSettingsImpl.DEFAULT)

  @Test
  fun everyElseKeywordAndElseEntryReportsOneFinding() {
    val found = findings(fixture)

    // ElseBranches.kt pins five: three `else` keywords (one of them an `else if` link) and two
    // `else ->` entries.
    assertEquals(5, found.size)
  }

  @Test
  fun eachFindingLandsOnTheElseToken() {
    val lines = findings(fixture).map { it.entity.location.source.line }.sorted()

    assertEquals(listOf(11, 19, 21, 29, 36), lines)
  }

  @Test
  fun ifWithoutElseAndWhenWithoutElseReportNothing() {
    val code = """
      fun clean(flag: Boolean, state: String): Int {
        if (flag) return 1
        return when (state) {
          "a" -> 2
          "b" -> 3
        }
      }
    """.trimIndent()

    assertEquals(emptyList<Finding>(), findings(code))
  }
}
