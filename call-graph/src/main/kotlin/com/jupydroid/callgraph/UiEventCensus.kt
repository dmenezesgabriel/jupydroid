package com.jupydroid.callgraph

import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType

/**
 * [EntryPointFamily.UI_EVENT]: a call inside a `@Composable` function that resolves to a public
 * method of a class whose supertype ends in `ViewModel` — the tap or keypress the user makes.
 *
 * Resolution is the point: the call's receiver is a variable, so only the front end can say which
 * declaration it names (`scripts/read_port_surface.py` records the wall a name match hits).
 */
internal class UiEventCensus(private val session: CallGraphSession) : FamilyCensus {
  override fun entriesIn(files: List<KtFile>): List<EntryPoint> {
    val calls = files.flatMap { file -> file.collectDescendantsOfType<KtCallExpression>() }
    val composableCalls = calls.filter { call -> SourceShape.isInsideComposable(call) }
    val methods = composableCalls.mapNotNull { call -> viewModelMethod(call) }
    val distinctMethods = methods.distinct()
    return distinctMethods.map { function -> entryOf(function) }
  }

  private fun viewModelMethod(call: KtCallExpression): KtNamedFunction? {
    val declaration = resolvedFunction(call)
    val eligible = declaration != null && isPublicViewModelMethod(declaration)
    return declaration.takeIf { eligible }
  }

  private fun resolvedFunction(call: KtCallExpression): KtNamedFunction? {
    val symbol = session.resolveCallee(call) ?: return null
    return symbol.psi as? KtNamedFunction
  }

  private fun isPublicViewModelMethod(function: KtNamedFunction): Boolean {
    val owner = PsiTreeUtil.getParentOfType(function, KtClass::class.java)
    val isPublic = !SourceShape.isNonPublic(function)
    return isPublic && owner != null && SourceShape.isViewModel(owner)
  }

  private fun entryOf(function: KtNamedFunction): EntryPoint {
    val path = SourceLocations.pathOf(function)
    val line = SourceLocations.lineOf(function)
    return EntryPoint(EntryPointFamily.UI_EVENT, SourceLocations.declarationName(function), path, line)
  }
}
