package com.jupydroid.callgraph

import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtBinaryExpression
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtUnaryExpression
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType

/**
 * Every read and write of a mutable site, resolved — the survey's second half. Only references
 * whose name can be a site are resolved (the census's short names bound the pass); each is resolved
 * to its declaration so `counter` lands on *the* `counter`, and the site it hits is the one
 * `MutableSiteCensus` already classified. A `synchronized(site)` argument is the acquisition, not
 * an access, so it is skipped before resolution. A reference that fails to resolve is recorded in
 * `unresolved` — the audit states what it could not resolve rather than reporting a smaller set.
 *
 * ```
 * SiteAccessors(session, census).accesses().accesses
 *   .forEach { println("${it.site.name} <- ${it.path}:${it.line}") }
 * ```
 */
class SiteAccessors(private val session: CallGraphSession, private val census: MutableSiteCensus) {
  private val shape = WalkNodeShape()
  private val contexts = ContextClassifier(session)
  private val locks = LockEvidence()

  fun accesses(): AccessResult {
    val names = siteShortNames()
    val lists = AccessLists()
    val files = session.ktFiles
    files.forEach { file -> collectIn(file, names, lists) }
    return AccessResult(lists.accesses, lists.unresolved)
  }

  private fun siteShortNames(): Set<String> {
    val sites = census.sites()
    val names = sites.map { site -> shortName(site) }
    return names.toSet()
  }

  private fun shortName(site: MutableSite): String {
    val name = site.name
    return name.substringAfterLast('.')
  }

  private fun collectIn(file: KtFile, names: Set<String>, lists: AccessLists) {
    val references =
      file.collectDescendantsOfType<KtNameReferenceExpression> { reference ->
        reference.getReferencedName() in names && CodeReference.isCode(reference)
      }
    references.forEach { reference -> classify(reference, lists) }
  }

  private fun classify(reference: KtNameReferenceExpression, lists: AccessLists) {
    if (locks.isLockOperand(reference)) return
    val symbol = session.resolveReference(reference)
    if (symbol == null) {
      lists.unresolved += unresolvedReference(reference)
      return
    }
    val site = siteAt(symbol.psi)
    if (site != null) lists.accesses += accessOf(reference, site)
  }

  private fun siteAt(psi: PsiElement?): MutableSite? {
    val declaration = psi as? KtElement ?: return null
    return census.siteOf(declaration)
  }

  private fun accessOf(reference: KtNameReferenceExpression, site: MutableSite): SiteAccess {
    val owner = shape.ownerOf(reference)
    val node = owner?.let { element -> shape.nodeIdOf(element) } ?: "<top level>"
    return SiteAccess(
      site,
      isWrite(reference),
      node,
      SourceLocations.pathOf(reference),
      SourceLocations.lineOf(reference),
      contexts.evidenceWithin(reference),
    )
  }

  private fun unresolvedReference(reference: KtNameReferenceExpression): UnresolvedReference = UnresolvedReference(
    reference.getReferencedName(),
    SourceLocations.pathOf(reference),
    SourceLocations.lineOf(reference),
  )

  /** An access assigns when it sits in an `=`/`+=`/`++` left position — `x = counter` stays a read. */
  private fun isWrite(reference: KtNameReferenceExpression): Boolean {
    val binary = PsiTreeUtil.getParentOfType(reference, KtBinaryExpression::class.java)
    if (isAssignmentOf(binary, reference)) return true
    val unary = PsiTreeUtil.getParentOfType(reference, KtUnaryExpression::class.java)
    return isIncrement(unary)
  }

  private fun isAssignmentOf(binary: KtBinaryExpression?, reference: KtNameReferenceExpression): Boolean {
    val left = binary?.left ?: return false
    val operator = binary.operationToken
    val assigning = operator in assignments
    return assigning && PsiTreeUtil.isAncestor(left, reference, false)
  }

  private fun isIncrement(unary: KtUnaryExpression?): Boolean {
    val token = unary?.operationToken ?: return false
    return token == KtTokens.PLUSPLUS || token == KtTokens.MINUSMINUS
  }

  private val assignments =
    setOf(KtTokens.EQ, KtTokens.PLUSEQ, KtTokens.MINUSEQ, KtTokens.MULTEQ, KtTokens.DIVEQ, KtTokens.PERCEQ)

  private class AccessLists {
    val accesses = mutableListOf<SiteAccess>()
    val unresolved = mutableListOf<UnresolvedReference>()
  }
}
