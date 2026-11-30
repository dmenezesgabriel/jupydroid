package com.jupydroid.callgraph

import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtFile

/**
 * The confinement an element's own body states, read from its enclosing call sites: the innermost
 * lock it sits under and the innermost context it was invoked on. `DispatcherEvidence` owns what a
 * call site says about its dispatcher, `LockEvidence` what it holds; this class owns the walk up
 * the ancestors and the rule that evidence only attaches inside a call's lambda body — a reference
 * in `synchronized(lock)`'s argument runs before the lock is taken, so it inherits.
 */
internal class ContextClassifier(private val session: CallGraphSession) {
  private val dispatchers = DispatcherEvidence(session)
  private val locks = LockEvidence()

  /** The confinement [element]'s own body states — `null` dispatcher when it inherits the caller's. */
  fun evidenceWithin(element: PsiElement): Confinement {
    val scan = EvidenceScan(element)
    var current = element.parent
    while (current != null && current !is KtFile) {
      scan.record(current)
      current = current.parent
    }
    return scan.confinement()
  }

  private fun insideLambda(call: KtCallExpression, element: PsiElement): Boolean {
    val arguments = call.lambdaArguments
    return arguments.any { argument -> PsiTreeUtil.isAncestor(argument, element, false) }
  }

  private inner class EvidenceScan(private val element: PsiElement) {
    private var dispatcher: AccessContext? = null
    private val held = mutableSetOf<String>()

    fun record(current: PsiElement) {
      val call = current as? KtCallExpression ?: return
      if (!insideLambda(call, element)) return
      if (dispatcher == null) dispatcher = dispatchers.of(call)
      held += locks.of(call)
    }

    fun confinement(): Confinement = Confinement(dispatcher, held)
  }
}
