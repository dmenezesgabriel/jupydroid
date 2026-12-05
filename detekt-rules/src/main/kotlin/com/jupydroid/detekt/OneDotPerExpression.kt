package com.jupydroid.detekt

import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.RequiresAnalysisApi
import dev.detekt.api.Rule
import dev.detekt.api.config
import org.jetbrains.kotlin.analysis.api.analyze
import org.jetbrains.kotlin.analysis.api.symbols.KaClassSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaPackageSymbol
import org.jetbrains.kotlin.idea.references.mainReference
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtQualifiedExpression
import java.net.URI

/**
 * One finding per expression that traverses more than one link — every `.` and `?.` in a
 * qualified chain is a link, and two or more means the caller reaches through its neighbour's
 * internals. `::` is a reference, not a traversal. Two documented exemptions: a chain whose head
 * resolves to a package or a type name (`kotlin.collections.listOf`) is qualification — the same
 * head test upstream's `MaxChainedCallsOnSameLine` uses (dev.detekt at 2.0.0-alpha.5,
 * `detekt-rules-style/.../MaxChainedCallsOnSameLine.kt`) — and a chain headed by a call producing
 * a `builderTypes` type (`StringBuilder().append(…).append(…)`) is a fluent builder. Needs type
 * resolution (`RequiresAnalysisApi`); the counted and uncounted cases are pinned in
 * `detekt-rules/src/test/resources/cases/DotChains.kt`.
 */
class OneDotPerExpression(config: Config) :
  Rule(
    config,
    "Ask the neighbour for the outcome — reach through at most one link.",
    URI.create("https://github.com/dmenezesgabriel/jupydroid/blob/main/AGENTS.md"),
  ),
  RequiresAnalysisApi {
  private val builderTypes: List<String> by config(defaultValue = emptyList())

  override fun visitQualifiedExpression(expression: KtQualifiedExpression) {
    if (expression.parent !is KtQualifiedExpression) checkOuterChain(expression)
    super.visitQualifiedExpression(expression)
  }

  private fun checkOuterChain(chain: KtQualifiedExpression) {
    val links = linkCount(chain)
    if (links < 2 || isExempt(headOf(chain))) return
    report(Finding(Entity.from(chain), "chains $links traversals — ask the neighbour for the outcome instead."))
  }

  private fun linkCount(chain: KtQualifiedExpression): Int {
    var links = 0
    var cursor: KtExpression = chain
    while (cursor is KtQualifiedExpression) {
      links++
      cursor = cursor.receiverExpression
    }
    return links
  }

  private fun headOf(chain: KtQualifiedExpression): KtExpression {
    var head: KtExpression = chain
    while (head is KtQualifiedExpression) head = head.receiverExpression
    return head
  }

  private fun isExempt(head: KtExpression): Boolean = isPackageOrTypeName(head) || buildsListedType(head)

  private fun isPackageOrTypeName(head: KtExpression): Boolean {
    if (head !is KtNameReferenceExpression) return false
    return analyze(head) {
      val symbol = head.mainReference.resolveToSymbol()
      symbol is KaPackageSymbol || symbol is KaClassSymbol
    }
  }

  private fun buildsListedType(head: KtExpression): Boolean {
    if (head !is KtCallExpression) return false
    return analyze(head) {
      head.expressionType?.expandedSymbol?.classId?.asFqNameString() in builderTypes
    }
  }
}
