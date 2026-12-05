package com.jupydroid.callgraph

import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtCallableReferenceExpression
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType

/**
 * [EntryPointFamily.UI_EVENT]: a call or a `::` reference inside a `@Composable` function that
 * resolves to a public method of a class whose supertype ends in `ViewModel` — the tap or keypress
 * the user makes. A reference is the same event as a call: `viewModel::editCell` is the callback a
 * cell edit invokes, and the walk reaches `editCell`'s body from it the way it does from `editCell()`.
 *
 * Resolution is the point: the site's receiver is a variable, so only the front end can say which
 * declaration it names (`scripts/read_port_surface.py` records the wall a name match hits). The
 * fixture `cases/EntryPoints.kt` writes both shapes down — the call and the reference — and the
 * shapes the family leaves alone.
 */
internal class UiEventCensus(private val session: CallGraphSession) : FamilyCensus {
  override fun entriesIn(files: List<KtFile>): List<EntryPoint> {
    val sites = sitesIn(files)
    val composableSites = sites.filter { site -> SourceShape.isInsideComposable(site) }
    val methods = composableSites.mapNotNull { site -> viewModelMethod(site) }
    val distinctMethods = methods.distinct()
    return distinctMethods.map { function -> entryOf(function) }
  }

  /** The two shapes that name a callable: a call, and a `::` reference. */
  private fun sitesIn(files: List<KtFile>): List<KtElement> {
    val calls = files.flatMap { file -> file.collectDescendantsOfType<KtCallExpression>() }
    val references = files.flatMap { file -> file.collectDescendantsOfType<KtCallableReferenceExpression>() }
    return calls + references
  }

  private fun viewModelMethod(site: KtElement): KtNamedFunction? {
    val declaration = resolvedFunction(site)
    val eligible = declaration != null && isPublicViewModelMethod(declaration)
    return declaration.takeIf { eligible }
  }

  private fun resolvedFunction(site: KtElement): KtNamedFunction? {
    val declaration = session.resolveCallsite(site)
    return declaration?.psi as? KtNamedFunction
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
