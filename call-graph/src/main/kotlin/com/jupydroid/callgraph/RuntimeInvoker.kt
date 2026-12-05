package com.jupydroid.callgraph

import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtLambdaExpression

/**
 * Which calls make their lambda argument a runtime-invoked body: `launch { … }`, `collect { … }`,
 * `LaunchedEffect { … }`, … The census counts those lambdas as entry points
 * (`RuntimeBodyCensus`), and the walk treats them as separate callable nodes whose calls belong to
 * the lambda — the runtime invokes the body, no call site in our code does.
 */
internal object RuntimeInvoker {
  /** The call names that invoke their lambda argument from the runtime, not from the caller. */
  private val invokers =
    setOf(
      "launch",
      "async",
      "collect",
      "collectLatest",
      "onEach",
      "LaunchedEffect",
      "DisposableEffect",
      "rememberCoroutineScope",
      "produceState",
      "repeatOnLifecycle",
    )

  /** The call is a named runtime invoker, e.g. `launch` in `launch { work() }`. */
  fun isRuntimeInvokerCall(call: KtCallExpression): Boolean {
    val callee = call.calleeExpression ?: return false
    return callee.text in invokers
  }

  /**
   * The lambda is passed as a lambda argument to a runtime-invoker call, so its body is invoked by
   * the runtime rather than evaluated inside the enclosing declaration.
   */
  fun isRuntimeBodyLambda(lambda: KtLambdaExpression): Boolean = invokerCallOf(lambda) != null

  /**
   * The runtime-invoker call a lambda is an argument of, e.g. the `launch { }` call for the
   * `{ work() }` lambda — or `null` when the lambda is not a runtime body.
   */
  fun invokerCallOf(lambda: KtLambdaExpression): KtCallExpression? {
    val argument = lambda.parent ?: return null
    val call = argument.parent as? KtCallExpression
    return call?.takeIf { candidate -> isRuntimeInvokerCall(candidate) }
  }
}
