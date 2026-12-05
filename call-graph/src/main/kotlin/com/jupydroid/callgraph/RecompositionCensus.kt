package com.jupydroid.callgraph

import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType

/**
 * [EntryPointFamily.RECOMPOSITION]: a function annotated `@Composable` — the runtime re-invokes it
 * whenever the state it reads changes, so every one of them is a path with a per-frame cost.
 */
internal class RecompositionCensus : FamilyCensus {
  override fun entriesIn(files: List<KtFile>): List<EntryPoint> {
    val functions = files.flatMap { file -> file.collectDescendantsOfType<KtNamedFunction>() }
    val composables = functions.filter { function -> SourceShape.hasAnnotation(function, "Composable") }
    return composables.map { function -> entryOf(function) }
  }

  private fun entryOf(function: KtNamedFunction): EntryPoint {
    val path = SourceLocations.pathOf(function)
    val line = SourceLocations.lineOf(function)
    return EntryPoint(EntryPointFamily.RECOMPOSITION, SourceLocations.declarationName(function), path, line)
  }
}
