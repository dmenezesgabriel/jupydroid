package com.jupydroid.callgraph

import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtCallableReferenceExpression
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.KtLoopExpression
import org.jetbrains.kotlin.psi.KtNamedDeclaration
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType

/**
 * What a walk node is, independent of the traversal: the callable boundary that owns a call site —
 * a named function, a class or object (its `init` blocks and property initializers), or a
 * runtime-body lambda (`RuntimeInvoker`) — the call sites and loops a node owns, and the id and
 * labels a report prints for it. Owned call sites are computed once per node, since one shape
 * instance drives every entry point's walk.
 */
internal class WalkNodeShape {
  /** Each node's owned call sites, computed once — one shape may serve many walks. */
  private val ownedSites = mutableMapOf<KtElement, List<KtElement>>()

  /**
   * The node [element]'s call or loop belongs to: the innermost callable boundary containing it.
   * Everything else (ordinary lambdas, blocks) belongs to the boundary that encloses them.
   */
  fun ownerOf(element: PsiElement): KtElement? {
    var current = element.parent
    while (current != null && current !is KtFile && !isCallableBoundary(current)) {
      current = current.parent
    }
    if (current is KtFile) return null
    return current as? KtElement
  }

  private fun isCallableBoundary(element: PsiElement): Boolean {
    if (element is KtLambdaExpression) return RuntimeInvoker.isRuntimeBodyLambda(element)
    return element is KtNamedFunction || element is KtClassOrObject
  }

  /**
   * The call sites [node] owns: a call expression or a `::` reference whose innermost callable
   * boundary is [node] itself. A reference names a body whoever holds it may invoke, so it is a
   * site like a call — the census and both walkers read this one list, so they cannot disagree on
   * what a site is.
   */
  fun ownedSitesOf(node: KtElement): List<KtElement> = ownedSites.getOrPut(node) { sitesOf(node) }

  private fun sitesOf(node: KtElement): List<KtElement> {
    val calls = node.collectDescendantsOfType<KtCallExpression>()
    val references = node.collectDescendantsOfType<KtCallableReferenceExpression>()
    val sites = calls + references
    return sites.filter { site -> ownerOf(site) === node }
  }

  /** The node's loop facts: the loops it owns and how many of its owned sites sit inside them. */
  fun nodeInfo(node: KtElement, nodeId: String, sites: List<KtElement>): WalkNode {
    val loops = ownedLoops(node)
    val inside = sites.count { site -> loops.any { loop -> isInside(loop, site) } }
    return WalkNode(nodeId, loops.size, inside)
  }

  private fun isInside(loop: KtLoopExpression, site: KtElement): Boolean = PsiTreeUtil.isAncestor(loop, site, false)

  private fun ownedLoops(node: KtElement): List<KtLoopExpression> {
    val descendants = node.collectDescendantsOfType<KtLoopExpression>()
    return descendants.filter { loop -> ownerOf(loop) === node }
  }

  /** The node's id: where it is written, its offset in the file and what to call it. */
  fun nodeIdOf(node: KtElement): String {
    val path = SourceLocations.pathOf(node)
    val offset = node.textOffset
    return "$path:$offset:${labelOf(node)}"
  }

  private fun labelOf(node: KtElement): String {
    if (node is KtClassOrObject) return node.name ?: "<object>"
    return functionOrLambdaLabel(node)
  }

  private fun functionOrLambdaLabel(node: KtElement): String {
    if (node is KtNamedFunction) return node.name ?: "<anonymous>"
    return "<lambda>"
  }

  /** The name a leaf line prints: the declaration's name when it has one, its id when it does not. */
  fun leafLabel(node: KtElement, nodeId: String): String {
    val named = (node as? KtNamedDeclaration)?.name
    return named ?: nodeId
  }
}
