package com.jupydroid.callgraph

import org.jetbrains.kotlin.analysis.api.symbols.KaCallableSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaNamedFunctionSymbol
import org.jetbrains.kotlin.analysis.api.symbols.KaSymbolModality
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtNamedFunction

/**
 * Every walkable declaration a resolved call reaches: the declaration itself and, when it is
 * overridable, every implementation of it. A call through one of our own interfaces resolves to the
 * interface's member, whose body is empty; without the overrides the walk would stop there and no
 * context would reach the code that actually runs (AUD-016's resolution semantics).
 *
 * ```
 * CallTargets(session).of(session.resolveCallee(call)).forEach { target -> visit(target) }
 * ```
 */
internal class CallTargets(private val session: CallGraphSession) {
  private val implementations = ImplementationIndex(session)

  fun of(symbol: KaCallableSymbol?): List<KtElement> {
    val declaration = WalkTarget.of(symbol) ?: return emptyList()
    return listOf(declaration) + overridesOf(declaration, symbol)
  }

  private fun overridesOf(declaration: KtElement, symbol: KaCallableSymbol?): List<KtNamedFunction> {
    val function = declaration as? KtNamedFunction
    if (function == null || !isOverridable(symbol)) return emptyList()
    return implementations.of(function)
  }

  private fun isOverridable(symbol: KaCallableSymbol?): Boolean =
    symbol is KaNamedFunctionSymbol && symbol.modality != KaSymbolModality.FINAL
}
