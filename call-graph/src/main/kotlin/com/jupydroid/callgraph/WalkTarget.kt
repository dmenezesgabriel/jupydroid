package com.jupydroid.callgraph

import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.analysis.api.symbols.KaCallableSymbol
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtConstructor
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtNamedFunction

/**
 * The walkable node a resolved callee is: our function, our class, or a constructor's class — the
 * same mapping the walk and the context pass both need, so a callee lands on one node either way.
 */
internal object WalkTarget {
  fun of(symbol: KaCallableSymbol?): KtElement? {
    val element = symbol?.psi
    if (element is KtNamedFunction || element is KtClassOrObject) return element
    val constructor = element as? KtConstructor<*>
    return constructor?.let { owner -> PsiTreeUtil.getParentOfType(owner, KtClassOrObject::class.java) }
  }
}
