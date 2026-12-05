package com.jupydroid.callgraph

import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtDotQualifiedExpression
import org.jetbrains.kotlin.psi.KtExpression

/**
 * What one call site says about the context its lambda body runs on: a dispatcher argument
 * (`withContext(Dispatchers.IO)`, resolving a parameter to its default), a scope receiver
 * (`viewModelScope.launch` is main, `applicationScope.launch` resolves to the `Dispatchers.IO` its
 * property was built with), a composition-scoped invoker (`LaunchedEffect`), or a raw thread
 * (`thread {}`, `post {}`, `execute {}`). A call that names none inherits. `DispatcherResolution`
 * owns reading a name's declaration back to the dispatcher it was built from.
 */
internal class DispatcherEvidence(session: CallGraphSession) {
  private val resolution = DispatcherResolution(session)

  fun of(call: KtCallExpression): AccessContext? {
    val name = calleeName(call) ?: return null
    return scopedEvidence(name, call) ?: composingEvidence(name) ?: threading(name, call)
  }

  private fun scopedEvidence(name: String, call: KtCallExpression): AccessContext? {
    if (name !in scopedInvokers) return null
    return argumentDispatcher(call) ?: scopeDispatcher(call)
  }

  private fun composingEvidence(name: String): AccessContext? {
    if (name !in composingInvokers) return null
    return AccessContext(ContextKind.MAIN, name)
  }

  private fun threading(name: String, call: KtCallExpression): AccessContext? {
    if (name !in threadingInvokers) return null
    val location = SourceLocations.pathOf(call)
    val line = SourceLocations.lineOf(call)
    return AccessContext(ContextKind.THREAD, "$name at ${location.substringAfterLast('/')}:$line")
  }

  /** The dispatcher a `withContext(ioDispatcher)` names, resolving the parameter to its default. */
  private fun argumentDispatcher(call: KtCallExpression): AccessContext? {
    val arguments = call.valueArguments
    val argument = arguments.firstOrNull() ?: return null
    val literal = resolution.namedIn(argument.text)
    val expression = argument.getArgumentExpression()
    return literal ?: resolution.of(expression)
  }

  /** The dispatcher a `<scope>.launch` receiver names: `viewModelScope` is main, a property resolves. */
  private fun scopeDispatcher(call: KtCallExpression): AccessContext? {
    val qualified = call.parent as? KtDotQualifiedExpression ?: return null
    val receiver = qualified.receiverExpression
    return mainScope(receiver) ?: resolution.of(receiver)
  }

  private fun mainScope(receiver: KtExpression): AccessContext? {
    val name = receiver.text
    if (name !in mainScopes) return null
    return AccessContext(ContextKind.MAIN, name)
  }

  private fun calleeName(call: KtCallExpression): String? {
    val callee = call.calleeExpression ?: return null
    return callee.text
  }

  private val scopedInvokers = setOf("withContext", "launch", "async", "runBlocking")

  private val composingInvokers = setOf("LaunchedEffect", "DisposableEffect", "produceState", "rememberCoroutineScope")

  private val threadingInvokers = setOf(
    "thread",
    "Thread",
    "post",
    "postDelayed",
    "postAtTime",
    "scheduleAtFixedRate",
    "scheduleWithFixedDelay",
    "execute",
    "submit",
  )

  private val mainScopes = setOf("viewModelScope", "lifecycleScope")
}
