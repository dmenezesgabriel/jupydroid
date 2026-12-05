package com.jupydroid.detekt

import dev.detekt.api.Config
import dev.detekt.api.RuleName
import dev.detekt.api.RuleSetProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.ServiceLoader

// The `META-INF/services` file is what puts this ruleset on detekt's classpath — a provider the
// loader cannot see is wired nowhere, so the registration artifact is tested, not assumed.
class JupydroidRuleSetProviderTest {

  @Test
  fun theServiceFileRegistersTheProvider() {
    val providers = ServiceLoader.load(RuleSetProvider::class.java).toList()

    assertTrue(providers.any { it is JupydroidRuleSetProvider })
  }

  private val ruleNames = listOf(
    "NestedControlFlowDepth",
    "NoAbbreviatedNames",
    "NoElse",
    "OneDotPerExpression",
  )

  @Test
  fun theRulesetServesItsRules() {
    val provider = JupydroidRuleSetProvider()
    val ruleSet = provider.instance()

    assertEquals("jupydroid", provider.ruleSetId.value)
    assertEquals(ruleNames.map(::RuleName).toSet(), ruleSet.rules.keys)
  }

  @Test
  fun everyServedRuleInstantiates() {
    val rules = JupydroidRuleSetProvider().instance().rules.values.map { it(Config.empty) }

    rules.forEach { assertNotNull(it) }
    assertEquals(ruleNames.sorted(), rules.map { it.ruleName.value }.sorted())
  }
}
