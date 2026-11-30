package com.jupydroid.callgraph

import org.jetbrains.kotlin.psi.KtFile

/** One entry-point family's predicate: the declarations it counts, over the analysed sources. */
internal interface FamilyCensus {
  fun entriesIn(files: List<KtFile>): List<EntryPoint>
}
