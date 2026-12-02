package com.jupydroid.callgraph

import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtSuperTypeListEntry
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType

/**
 * [EntryPointFamily.PLATFORM_CALLBACK]: an `override` whose containing class has a supertype the
 * analysed sources do not declare, so the platform or a library owns the contract and invokes it.
 *
 * `PlatformEntry : Comparable<PlatformEntry>` counts; `LocalOverride : LocalCallback` does not,
 * because `LocalCallback` is ours. Both are pinned in
 * `call-graph/src/test/resources/cases/EntryPoints.kt`.
 */
internal class PlatformCallbackCensus(private val projectClassNames: Set<String>) : FamilyCensus {
  override fun entriesIn(files: List<KtFile>): List<EntryPoint> {
    val functions = files.flatMap { file -> file.collectDescendantsOfType<KtNamedFunction>() }
    val overrides = functions.filter { function -> function.hasModifier(KtTokens.OVERRIDE_KEYWORD) }
    val platform = overrides.filter { function -> overridesAPlatformContract(function) }
    return platform.map { function -> entryOf(function) }
  }

  private fun overridesAPlatformContract(function: KtNamedFunction): Boolean {
    val owner = PsiTreeUtil.getParentOfType(function, KtClass::class.java)
    val entries = owner?.getSuperTypeListEntries() ?: return false
    return entries.any { entry -> isExternalSupertype(entry) }
  }

  private fun isExternalSupertype(entry: KtSuperTypeListEntry): Boolean {
    val name = SourceShape.simpleTypeName(entry) ?: return false
    return name !in projectClassNames
  }

  private fun entryOf(function: KtNamedFunction): EntryPoint {
    val path = SourceLocations.pathOf(function)
    val line = SourceLocations.lineOf(function)
    return EntryPoint(EntryPointFamily.PLATFORM_CALLBACK, SourceLocations.declarationName(function), path, line)
  }
}
