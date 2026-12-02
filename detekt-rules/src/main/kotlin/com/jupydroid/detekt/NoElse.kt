package com.jupydroid.detekt

import com.intellij.psi.PsiElement
import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import org.jetbrains.kotlin.psi.KtIfExpression
import org.jetbrains.kotlin.psi.KtWhenEntry
import java.net.URI

/**
 * One finding per `else` leaf: an `if`'s else keyword — each link of an `else if` chain is its own
 * `else` — and a `when` entry's `else ->`. The Working Agreement's "early returns over nested ifs"
 * (AGENTS.md, code style) as a predicate detekt can count; the counted and uncounted cases are
 * pinned in `detekt-rules/src/test/resources/cases/ElseBranches.kt`.
 */
class NoElse(config: Config) :
  Rule(
    config,
    "Guard the edge and return early, or make the `when` exhaustive over a sealed type or enum.",
    URI.create("https://github.com/dmenezesgabriel/jupydroid/blob/main/AGENTS.md"),
  ) {
  override fun visitIfExpression(expression: KtIfExpression) {
    expression.elseKeyword?.let { reportElse(it, "`else` keyword") }
    super.visitIfExpression(expression)
  }

  override fun visitWhenEntry(entry: KtWhenEntry) {
    if (entry.isElse) reportElse(entry, "`else ->` entry")
    super.visitWhenEntry(entry)
  }

  private fun reportElse(element: PsiElement, kind: String) {
    report(Finding(Entity.from(element), "An $kind is a second path a reader must hold."))
  }
}
