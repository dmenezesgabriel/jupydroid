package com.jupydroid.callgraph

import com.intellij.psi.PsiElement
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtCallableReferenceExpression
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType

/**
 * What a call site is, decided once: a call expression or a `::` callable reference. Kotlin PSI has
 * exactly those two shapes that name a callable, so a reference is a site exactly as a call is — the
 * body it names is the body whoever holds it may invoke (ADR-0189).
 *
 * The census collects a file's sites with [sitesIn]; `WalkNodeShape.ownedSitesOf` keeps the ones
 * each walk node owns, and both walkers read that list, so the graph and the contexts cannot
 * disagree on what a site is.
 *
 * ```
 * CallSiteShape.sitesIn(ktFile).forEach { site -> session.resolveCallsite(site) }
 * ```
 */
internal object CallSiteShape {
  fun sitesIn(element: PsiElement): List<KtElement> {
    val calls = element.collectDescendantsOfType<KtCallExpression>()
    val references = element.collectDescendantsOfType<KtCallableReferenceExpression>()
    return calls + references
  }
}
