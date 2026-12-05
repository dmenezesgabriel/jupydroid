package com.jupydroid.detekt

import com.intellij.psi.PsiErrorElement
import com.intellij.psi.util.PsiTreeUtil
import dev.detekt.test.utils.compileContentForTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

// Every file under `cases/` is the written-down predicate of one rule: it pins what the rule
// counts and what it leaves alone. That only holds if the Kotlin is real — a fixture that fails
// to parse proves nothing — so each one is compiled before any rule test gets to read it.
class RuleFixturesCompileTest {
  private val casesDir =
    requireNotNull(javaClass.getResource("/cases")) {
      "the cases/ fixture directory is not on the test classpath"
    }.let { File(it.toURI()) }

  @Test
  fun everyFixtureParsesAsRealKotlin() {
    val fixtures = casesDir.listFiles { file -> file.extension == "kt" }.orEmpty()

    assertTrue("no fixtures found under cases/", fixtures.isNotEmpty())
    fixtures.forEach { fixture ->
      val ktFile = compileContentForTest(fixture.readText(), fixture.name)
      val errors = PsiTreeUtil.findChildrenOfType(ktFile, PsiErrorElement::class.java)
      assertEquals("${fixture.name} does not parse cleanly", emptyList<PsiErrorElement>(), errors.toList())
    }
  }
}
