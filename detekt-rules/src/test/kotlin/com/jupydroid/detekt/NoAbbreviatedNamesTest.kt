package com.jupydroid.detekt

import dev.detekt.api.Config
import dev.detekt.api.Finding
import dev.detekt.test.utils.compileContentForTest
import org.jetbrains.kotlin.config.LanguageVersionSettingsImpl
import org.junit.Assert.assertEquals
import org.junit.Test

class NoAbbreviatedNamesTest {
  private val fixture =
    requireNotNull(javaClass.getResource("/cases/AbbreviatedNames.kt")) {
      "cases/AbbreviatedNames.kt is not on the test classpath"
    }.readText()

  private val dictionary = MapConfig(
    mapOf("abbreviations" to listOf("mgr", "calc", "num", "tmp", "btn", "cfg")),
  )

  private fun findings(code: String, config: Config = Config.empty): List<Finding> =
    NoAbbreviatedNames(config).visitFile(compileContentForTest(code), LanguageVersionSettingsImpl.DEFAULT)

  @Test
  fun everyDeclaredNameInTheDictionaryReportsOneFinding() {
    val found = findings(fixture, dictionary)

    // AbbreviatedNames.kt pins eight: `Mgr`, `calc`, `num`, `tmp`, `calcTotal` (the `calc`
    // token), `num` again, `btn` and `Cfg`. `repo` is out because the dictionary omits it; `i`,
    // `e`, `x` and `inner` are the carve-outs and an ordinary name.
    assertEquals(8, found.size)
  }

  @Test
  fun eachFindingLandsOnTheName() {
    val lines = findings(fixture, dictionary).map { it.entity.location.source.line }.sorted()

    assertEquals(listOf(13, 15, 15, 17, 22, 22, 26, 30), lines)
  }

  @Test
  fun anEmptyDictionaryReportsNothing() {
    assertEquals(emptyList<Finding>(), findings(fixture))
  }

  @Test
  fun theDictionaryIsCaseInsensitive() {
    val code = """
      val cfg = 1
      class Btn
      fun count(mgr: Int) = mgr
    """.trimIndent()

    assertEquals(3, findings(code, dictionary).size)
  }
}
