package com.jupydroid.callgraph

import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtProperty
import org.jetbrains.kotlin.psi.KtTypeReference

/**
 * The kind a declaration is — the container names the kind, `var` or `val` — and its `@Volatile`
 * evidence. Classification is by *name* (a call's callee, a type's simple name), because the
 * containers resolve opaque without the kotlinx and Compose jars — `MutableSiteKind`'s table owns
 * the names. Pinned by `cases/MutableSites.kt`.
 */
internal class SiteClassifier {
  /** A member or top-level property's kind: the container wins over `var` (`var backing = MutableStateFlow(0)`). */
  fun kindOf(property: KtProperty): MutableSiteKind? {
    if (!property.isVar) return containerKindOf(property)
    return containerKindOf(property) ?: MutableSiteKind.VAR
  }

  /** A captured local's kind: a `var` is shared through the capture itself; a container keeps its kind. */
  fun localKindOf(property: KtProperty): MutableSiteKind? {
    if (property.isVar) return MutableSiteKind.CAPTURED_LOCAL
    return containerKindOf(property)
  }

  /** A constructor property's kind (`var sized`, `val items: MutableList`) — same rule as a member. */
  fun kindOf(parameter: KtParameter): MutableSiteKind? {
    if (parameter.isMutable) return parameterContainerKind(parameter) ?: MutableSiteKind.VAR
    return parameterContainerKind(parameter)
  }

  fun isVolatile(property: KtProperty): Boolean = SourceShape.hasAnnotation(property, "Volatile")

  private fun containerKindOf(property: KtProperty): MutableSiteKind? =
    namesOf(property).firstNotNullOfOrNull { name -> MutableSiteKind.forContainerName(name) }

  private fun namesOf(property: KtProperty): List<String> = listOfNotNull(
    callNameOf(property.initializer),
    callNameOf(property.delegateExpression),
    typeNameOf(property.typeReference),
  )

  private fun parameterContainerKind(parameter: KtParameter): MutableSiteKind? =
    listOfNotNull(typeNameOf(parameter.typeReference), callNameOf(parameter.defaultValue))
      .firstNotNullOfOrNull { name -> MutableSiteKind.forContainerName(name) }

  private fun callNameOf(expression: KtExpression?): String? {
    val call = expression as? KtCallExpression
    val callee = call?.calleeExpression ?: return null
    return callee.text
  }

  private fun typeNameOf(reference: KtTypeReference?): String? {
    val text = reference?.text ?: return null
    val head = text.substringBefore('<')
    return head.substringAfterLast('.')
  }
}
