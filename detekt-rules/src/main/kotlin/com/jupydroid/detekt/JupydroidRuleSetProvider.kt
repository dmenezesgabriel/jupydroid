package com.jupydroid.detekt

import dev.detekt.api.RuleName
import dev.detekt.api.RuleSet
import dev.detekt.api.RuleSetId
import dev.detekt.api.RuleSetProvider

/**
 * The entry detekt's ServiceLoader finds (see `META-INF/services/dev.detekt.api.RuleSetProvider`).
 * Adding a rule is adding one entry to the map — the provider is the single registry, so a new
 * predicate lands as new code in one file, not an edit scattered across the module.
 */
class JupydroidRuleSetProvider : RuleSetProvider {
  override val ruleSetId: RuleSetId = RuleSetId("jupydroid")

  override fun instance(): RuleSet = RuleSet(
    ruleSetId,
    mapOf(
      RuleName("NestedControlFlowDepth") to ::NestedControlFlowDepth,
      RuleName("NoAbbreviatedNames") to ::NoAbbreviatedNames,
      RuleName("NoElse") to ::NoElse,
      RuleName("OneDotPerExpression") to ::OneDotPerExpression,
    ),
  )
}
