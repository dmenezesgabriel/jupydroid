package com.jupydroid.callgraph

import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtLambdaArgument
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType

/**
 * [EntryPointFamily.RUNTIME_BODY]: the lambda argument of a runtime-invoking call — `launch`,
 * `collect`, `LaunchedEffect`, … The runtime invokes the body; no call site in our code does, so a
 * walk that started only from our own call sites would never enter it.
 *
 * The family is pinned by the call's name and the presence of a lambda argument. A local function
 * that happens to be named `launch` would be counted too; the walk records the resolved callee where
 * it can, so the misclassification is visible rather than hidden.
 */
internal class RuntimeBodyCensus : FamilyCensus {
  override fun entriesIn(files: List<KtFile>): List<EntryPoint> {
    val calls = files.flatMap { file -> file.collectDescendantsOfType<KtCallExpression>() }
    val invokers = calls.filter { call -> isRuntimeInvoker(call) }
    return invokers.flatMap { call -> lambdaEntries(call) }
  }

  private fun isRuntimeInvoker(call: KtCallExpression): Boolean {
    val callee = call.calleeExpression ?: return false
    val name = callee.text
    return name in runtimeInvokers
  }

  private fun lambdaEntries(call: KtCallExpression): List<EntryPoint> {
    val callee = call.calleeExpression ?: return emptyList()
    val callName = callee.text
    val callerName = SourceLocations.enclosingFunctionName(call)
    val arguments = call.lambdaArguments
    return arguments.mapNotNull { argument -> lambdaEntry(argument, callName, callerName) }
  }

  private fun lambdaEntry(argument: KtLambdaArgument, callName: String, callerName: String): EntryPoint? {
    val lambda = argument.getLambdaExpression() ?: return null
    val path = SourceLocations.pathOf(lambda)
    val line = SourceLocations.lineOf(lambda)
    return EntryPoint(EntryPointFamily.RUNTIME_BODY, "$callName at $callerName", path, line)
  }

  private companion object {
    /** The calls whose lambda argument the runtime invokes; the name is the pin, the body the entry. */
    val runtimeInvokers =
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
  }
}
