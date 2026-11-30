package com.jupydroid.callgraph

import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression

/**
 * What one call site holds while its lambda body runs: `mutex.withLock { }` holds `mutex`, and
 * `synchronized(gate) { }` holds `gate`. A lock's name is the receiver's or argument's source text,
 * so two accesses under the same declaration compare equal.
 */
internal class LockEvidence {
  fun of(call: KtCallExpression): Set<String> {
    val name = calleeName(call) ?: return emptySet()
    return (withLock(name, call) ?: synchronizedLock(name, call)).orEmpty()
  }

  private fun withLock(name: String, call: KtCallExpression): Set<String>? {
    if (name !in withLockNames) return null
    return setOf(receiverOf(call) ?: name)
  }

  private fun synchronizedLock(name: String, call: KtCallExpression): Set<String>? {
    if (name != "synchronized") return null
    return argumentOf(call)?.let { lock -> setOf(lock) }
  }

  private fun receiverOf(call: KtCallExpression): String? {
    val qualified = call.parent as? KtDotQualifiedExpression ?: return null
    val receiver = qualified.receiverExpression
    return receiver.text
  }

  private fun argumentOf(call: KtCallExpression): String? {
    val arguments = call.valueArguments
    val argument = arguments.firstOrNull() ?: return null
    return argument.text
  }

  private fun calleeName(call: KtCallExpression): String? {
    val callee = call.calleeExpression ?: return null
    return callee.text
  }

  private val withLockNames = setOf("withLock", "withReadLock", "withWriteLock")
}
