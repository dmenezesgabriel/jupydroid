package com.jupydroid.detekt

import dev.detekt.api.Config
import dev.detekt.api.Finding
import dev.detekt.test.utils.compileContentForTest
import org.jetbrains.kotlin.config.LanguageVersionSettingsImpl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NestedControlFlowDepthTest {
  private val fixture =
    requireNotNull(javaClass.getResource("/cases/NestedControlFlow.kt")) {
      "cases/NestedControlFlow.kt is not on the test classpath"
    }.readText()

  private fun findings(code: String, config: Config = Config.empty): List<Finding> =
    NestedControlFlowDepth(config).visitFile(compileContentForTest(code), LanguageVersionSettingsImpl.DEFAULT)

  @Test
  fun everyFunctionNestingBeyondOneLevelReportsOneFinding() {
    val found = findings(fixture)

    // NestedControlFlow.kt pins depth per function: ifInsideFor, lambdaAddsOneLevel and
    // ifInsideCatch nest 2, controlThroughLambda nests 3, localFunctionResets nests 2 in the
    // outer while its local `bump` starts a fresh count and reports nothing of its own.
    assertEquals(5, found.size)
  }

  @Test
  fun eachFindingLandsOnTheFunctionName() {
    val lines = findings(fixture).map { it.entity.location.source.line }.sorted()

    assertEquals(listOf(20, 31, 41, 54, 75), lines)
  }

  @Test
  fun theAllowedDepthIsConfigurable() {
    val found = findings(fixture, MapConfig(mapOf("allowedDepth" to 2)))

    assertEquals(1, found.size)
    assertTrue(found.single().message.contains("3"))
  }

  @Test
  fun flatAndSingleLevelFunctionsReportNothing() {
    val code = """
      fun clean(items: List<Int>): Int {
        var total = 0
        for (item in items) {
          total += item
        }
        return total
      }
    """.trimIndent()

    assertEquals(emptyList<Finding>(), findings(code))
  }
}
