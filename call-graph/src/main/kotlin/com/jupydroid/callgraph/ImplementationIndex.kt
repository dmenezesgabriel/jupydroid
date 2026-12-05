package com.jupydroid.callgraph

import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType

/**
 * Which functions override a declaration, indexed once per session: the implementations an
 * overridable call reaches. A call through one of our own interfaces resolves to the interface's
 * member, whose body is empty — the overrides are what runs, so the walk and the context pass both
 * ask this index rather than stopping at the declaration.
 *
 * ```
 * ImplementationIndex(session).of(interfaceMember).map { it.name }   // the overrides
 * ```
 */
internal class ImplementationIndex(private val session: CallGraphSession) {
  private val byDeclaration: Map<KtNamedFunction, List<KtNamedFunction>> by lazy { index() }

  fun of(declaration: KtNamedFunction): List<KtNamedFunction> {
    val found = byDeclaration[declaration]
    return found.orEmpty()
  }

  private fun index(): Map<KtNamedFunction, List<KtNamedFunction>> {
    val found = mutableMapOf<KtNamedFunction, MutableList<KtNamedFunction>>()
    val files = session.ktFiles
    files.forEach { file -> indexFile(file, found) }
    return found
  }

  private fun indexFile(file: KtFile, found: MutableMap<KtNamedFunction, MutableList<KtNamedFunction>>) {
    val declared = file.collectDescendantsOfType<KtNamedFunction>()
    val overrides = declared.filter { function -> function.hasModifier(KtTokens.OVERRIDE_KEYWORD) }
    overrides.forEach { override -> indexOverride(override, found) }
  }

  private fun indexOverride(
    override: KtNamedFunction,
    found: MutableMap<KtNamedFunction, MutableList<KtNamedFunction>>,
  ) {
    val declarations = session.overriddenFunctionsOf(override)
    declarations.forEach { declaration ->
      found.getOrPut(declaration) { mutableListOf() } += override
    }
  }
}
