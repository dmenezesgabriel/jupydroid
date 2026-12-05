package com.jupydroid.callgraph

import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtExpression
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtParameter
import org.jetbrains.kotlin.psi.KtProperty

/**
 * What dispatcher a name was built from: `Dispatchers.IO` written out, or a name — a parameter with
 * a default (`ioDispatcher: CoroutineDispatcher = Dispatchers.IO`), a property's initializer
 * (`applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)`) — resolved through the
 * front end to the declaration it names, so the survey reads the dispatcher the app really uses.
 */
internal class DispatcherResolution(private val session: CallGraphSession) {
  /** The context `text` names when it spells a `Dispatchers.X` — `null` when it names none. */
  fun namedIn(text: String): AccessContext? {
    val match = dispatcherPattern.find(text) ?: return null
    val name = match.groupValues[1]
    return AccessContext(ContextKind.DISPATCHER, "Dispatchers.$name")
  }

  /** The context [expression] resolves to through its declaration's default or initializer. */
  fun of(expression: KtExpression?): AccessContext? {
    val text = initializerTextOf(expression) ?: return null
    return namedIn(text)
  }

  private fun initializerTextOf(expression: KtExpression?): String? {
    val declaration = declarationOf(expression) ?: return null
    return initializerText(declaration)
  }

  private fun declarationOf(expression: KtExpression?): KtElement? {
    val reference = expression as? KtNameReferenceExpression ?: return null
    return resolvedDeclaration(reference)
  }

  private fun resolvedDeclaration(reference: KtNameReferenceExpression): KtElement? {
    val symbol = session.resolveReference(reference) ?: return null
    return symbol.psi as? KtElement
  }

  private fun initializerText(declaration: KtElement): String? {
    val parameter = declaration as? KtParameter
    val property = declaration as? KtProperty
    val value = parameter?.defaultValue ?: property?.initializer ?: return null
    return value.text
  }

  private val dispatcherPattern = Regex("Dispatchers\\.(\\w+)")
}
