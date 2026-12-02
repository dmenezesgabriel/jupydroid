package com.jupydroid.detekt

import dev.detekt.api.Config
import dev.detekt.api.Finding
import dev.detekt.test.utils.KotlinAnalysisApiEngine
import org.jetbrains.kotlin.config.LanguageVersionSettingsImpl
import org.junit.Assert.assertEquals
import org.junit.Test

// OneDotPerExpression resolves the chain head's symbol, so its fixture needs a session-backed
// KtFile: `detekt-test`'s `lintWithContext` is unusable at alpha.5 (see libs.versions.toml), and
// `KotlinAnalysisApiEngine` is the same session `lintWithContext` wraps.
class OneDotPerExpressionTest {
  private val fixture =
    requireNotNull(javaClass.getResource("/cases/DotChains.kt")) {
      "cases/DotChains.kt is not on the test classpath"
    }.readText()

  private fun findings(code: String, config: Config = Config.empty): List<Finding> =
    KotlinAnalysisApiEngine().use { engine ->
      OneDotPerExpression(config).visitFile(engine.compile(code), LanguageVersionSettingsImpl.DEFAULT)
    }

  private fun withBuilders() = MapConfig(mapOf("builderTypes" to listOf("java.lang.StringBuilder")))

  @Test
  fun chainsBeyondOneDotReportOneFindingEach() {
    val found = findings(fixture, withBuilders())

    // DotChains.kt pins: `builder.append("x").length` and `text?.trim()?.length` are two-link
    // traversals; the StringBuilder pipeline is exempt under builderTypes; the package head and
    // `::` never count.
    assertEquals(2, found.size)
  }

  @Test
  fun eachFindingLandsOnTheChain() {
    val lines = findings(fixture, withBuilders()).map { it.entity.location.source.line }.sorted()

    assertEquals(listOf(16, 20), lines)
  }

  @Test
  fun aBuilderChainCountsWithoutTheExemption() {
    val found = findings(fixture)

    // builderTypes defaults to empty: `StringBuilder().append("a").append("b").toString()` is a
    // three-link chain like any other.
    assertEquals(3, found.size)
  }

  @Test
  fun oneDotPackageHeadsAndReferencesReportNothing() {
    val code = """
      fun clean(name: StringBuilder): Pair<Int, (String) -> Int> =
        name.capacity() to String::length
      fun qualified(): List<Int> = kotlin.collections.listOf(1)
    """.trimIndent()

    assertEquals(emptyList<Finding>(), findings(code))
  }
}
