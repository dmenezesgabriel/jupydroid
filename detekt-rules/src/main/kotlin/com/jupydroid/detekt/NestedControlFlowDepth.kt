package com.jupydroid.detekt

import dev.detekt.api.Config
import dev.detekt.api.Entity
import dev.detekt.api.Finding
import dev.detekt.api.Rule
import dev.detekt.api.config
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtDoWhileExpression
import org.jetbrains.kotlin.psi.KtForExpression
import org.jetbrains.kotlin.psi.KtIfExpression
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtTreeVisitorVoid
import org.jetbrains.kotlin.psi.KtTryExpression
import org.jetbrains.kotlin.psi.KtWhenExpression
import org.jetbrains.kotlin.psi.KtWhileExpression
import java.net.URI

/**
 * One finding per function whose control-flow nesting exceeds `allowedDepth` (default 1).
 * Depth counts enclosing `if`, `when`, `for`, `while`, `do..while` and `try` — `catch`/`finally`
 * are parts of their `try` — plus one level per lambda, since a `let`, `apply` or Compose
 * content block still nests what it wraps. A nested named declaration starts a fresh count.
 * The Working Agreement's "max 2 levels of indentation" (AGENTS.md, code style) as a predicate
 * detekt can count; the counted and uncounted cases are pinned in
 * `detekt-rules/src/test/resources/cases/NestedControlFlow.kt`.
 */
class NestedControlFlowDepth(config: Config) :
  Rule(
    config,
    "Split the function or guard its edge and return early — a reader holds one level at a time.",
    URI.create("https://github.com/dmenezesgabriel/jupydroid/blob/main/AGENTS.md"),
  ) {
  private val allowedDepth: Int by config(defaultValue = 1)

  override fun visitNamedFunction(function: KtNamedFunction) {
    val depth = deepestNesting(function)
    if (depth > allowedDepth) {
      report(
        Finding(
          Entity.from(function.nameIdentifier ?: function),
          "nests control flow $depth levels deep — allowed is $allowedDepth.",
        ),
      )
    }
    super.visitNamedFunction(function)
  }

  private fun deepestNesting(function: KtNamedFunction): Int {
    val walker = ControlFlowDepthWalker()
    function.bodyExpression?.accept(walker)
    return walker.maxDepth
  }
}

/** Tracks the running depth; a named declaration is a boundary, not another level. */
private class ControlFlowDepthWalker : KtTreeVisitorVoid() {
  private var depth = 0
  var maxDepth = 0
    private set

  override fun visitNamedFunction(function: KtNamedFunction) = Unit
  override fun visitClassOrObject(classOrObject: KtClassOrObject) = Unit

  override fun visitIfExpression(expression: KtIfExpression) = descend { super.visitIfExpression(expression) }

  override fun visitWhenExpression(expression: KtWhenExpression) = descend { super.visitWhenExpression(expression) }

  override fun visitForExpression(expression: KtForExpression) = descend { super.visitForExpression(expression) }

  override fun visitWhileExpression(expression: KtWhileExpression) = descend { super.visitWhileExpression(expression) }

  override fun visitDoWhileExpression(expression: KtDoWhileExpression) =
    descend { super.visitDoWhileExpression(expression) }

  override fun visitTryExpression(expression: KtTryExpression) = descend { super.visitTryExpression(expression) }

  override fun visitLambdaExpression(lambdaExpression: KtLambdaExpression) =
    descend { super.visitLambdaExpression(lambdaExpression) }

  private fun descend(visit: () -> Unit) {
    depth++
    maxDepth = maxOf(maxDepth, depth)
    visit()
    depth--
  }
}
