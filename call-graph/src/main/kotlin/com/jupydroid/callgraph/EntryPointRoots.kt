package com.jupydroid.callgraph

import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType

/**
 * Where each family's entry point starts its walk: the declaration the census pinned. A runtime
 * body locates its own lambda — two bodies can share a path:line, so the invoker name in the
 * entry's name (`launch at outer`) discriminates; the other families locate their named function.
 */
internal class EntryPointRoots(private val session: CallGraphSession) {
  fun rootOf(entryPoint: EntryPoint): KtElement? = when (entryPoint.family) {
    EntryPointFamily.RUNTIME_BODY -> runtimeLambdaAt(entryPoint)
    EntryPointFamily.PLATFORM_CALLBACK,
    EntryPointFamily.UI_EVENT,
    EntryPointFamily.RECOMPOSITION,
    -> namedFunctionAt(entryPoint)
  }

  private fun namedFunctionAt(entryPoint: EntryPoint): KtNamedFunction? {
    val files = session.ktFiles
    val functions = files.flatMap { file -> file.collectDescendantsOfType<KtNamedFunction>() }
    return functions.firstOrNull { function -> matchesFunction(function, entryPoint) }
  }

  private fun matchesFunction(function: KtNamedFunction, entryPoint: EntryPoint): Boolean {
    val path = SourceLocations.pathOf(function)
    val line = SourceLocations.lineOf(function)
    val name = function.name
    return path == entryPoint.path && line == entryPoint.line && name == simpleNameOf(entryPoint)
  }

  private fun simpleNameOf(entryPoint: EntryPoint): String {
    val name = entryPoint.name
    return name.substringAfterLast('.')
  }

  private fun runtimeLambdaAt(entryPoint: EntryPoint): KtLambdaExpression? {
    val files = session.ktFiles
    val lambdas = files.flatMap { file -> file.collectDescendantsOfType<KtLambdaExpression>() }
    return lambdas.firstOrNull { lambda -> matchesLambda(lambda, entryPoint) }
  }

  private fun matchesLambda(lambda: KtLambdaExpression, entryPoint: EntryPoint): Boolean {
    val invoker = RuntimeInvoker.invokerCallOf(lambda) ?: return false
    val callee = invoker.calleeExpression
    val samePath = SourceLocations.pathOf(lambda) == entryPoint.path
    val sameLine = SourceLocations.lineOf(lambda) == entryPoint.line
    return samePath && sameLine && callee != null && callee.text == invokerNameOf(entryPoint)
  }

  private fun invokerNameOf(entryPoint: EntryPoint): String {
    val name = entryPoint.name
    return name.substringBefore(" at ")
  }
}
