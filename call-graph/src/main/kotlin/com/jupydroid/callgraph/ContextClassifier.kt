package com.jupydroid.callgraph

import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNamedFunction

/**
 * The confinement an element's own body states, read from its enclosing call sites: the innermost
 * lock it sits under and the innermost context it was invoked on. `DispatcherEvidence` owns what a
 * call site says about its dispatcher, `LockEvidence` what it holds, `MonitorEvidence` the monitor
 * a `@Synchronized` function holds; this class owns the walk up the ancestors and two rules — an
 * access only attaches a lock inside a call's lambda body (a reference in `synchronized(lock)`'s
 * argument runs before the lock is taken), and a lock is held only where its body runs: a lambda a
 * runtime invokes later does not inherit the locks held where it was created.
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
    private var escaped = false
    private val held = mutableSetOf<String>()

    fun record(current: PsiElement) {
      when (current) {
        is KtNamedFunction -> recordMonitor(current)
        is KtCallExpression -> recordCall(current)
      }
    }

    private fun recordMonitor(function: KtNamedFunction) {
      if (escaped) return
      MonitorEvidence.of(function)?.let { monitor -> held += monitor }
    }

    private fun recordCall(call: KtCallExpression) {
      if (!insideLambda(call, element)) return
      if (dispatcher == null) dispatcher = dispatchers.of(call)
      if (!RuntimeInvoker.isRuntimeInvokerCall(call)) {
        if (!escaped) held += locks.of(call)
        return
      }
      escaped = true
    }

    fun confinement(): Confinement = Confinement(dispatcher, held)
  }
}
