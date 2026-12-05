package com.jupydroid.callgraph

import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.psi.KtDeclarationWithBody
import org.jetbrains.kotlin.psi.KtLambdaExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType

/**
 * Whether a local escapes its function into a lambda — the capture is what makes a local shared.
 * Resolution decides, never a name match: `launch { collected += 1 }` counts because `collected`
 * resolves to the local `var`; any lambda counts (`forEach`), and a read captures as much as a
 * write. Pinned by `cases/MutableSites.kt`'s `spawn()`.
 */
internal class LocalCapture(private val session: CallGraphSession) {
  fun escapes(property: KtProperty): Boolean {
    val body = PsiTreeUtil.getParentOfType(property, KtDeclarationWithBody::class.java) ?: return false
    val lambdas = body.collectDescendantsOfType<KtLambdaExpression>()
    val references = lambdas.flatMap { lambda -> referencesIn(lambda, property.name) }
    return references.any { reference -> resolvesTo(reference, property) }
  }

  private fun referencesIn(lambda: KtLambdaExpression, name: String?): List<KtNameReferenceExpression> =
    lambda.collectDescendantsOfType<KtNameReferenceExpression> { reference -> reference.getReferencedName() == name }

  private fun resolvesTo(reference: KtNameReferenceExpression, property: KtProperty): Boolean {
    val symbol = session.resolveReference(reference)
    return symbol?.psi == property
  }
}
