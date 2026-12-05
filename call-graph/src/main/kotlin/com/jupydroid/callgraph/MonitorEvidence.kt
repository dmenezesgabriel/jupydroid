package com.jupydroid.callgraph

import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtNamedFunction

/**
 * The monitor a `@Synchronized` function holds for its whole body: the receiver's own monitor, so
 * every annotated method of one class names the same lock. A top-level function locks the file
 * facade's instance, so the file names it.
 *
 * A monitor's name is the class's, not an instance's — the same source-text limit [LockEvidence]
 * carries, where two `mutex` locals compare equal. `confinement/Confinement.kt`'s
 * `SynchronizedFold` pins that a helper called under the monitor inherits it.
 */
internal object MonitorEvidence {
  /** The lock name `function` holds, or `null` when it is not annotated `@Synchronized`. */
  fun of(function: KtNamedFunction): String? {
    val annotated = SourceShape.hasAnnotation(function, "Synchronized")
    if (!annotated) return null
    return monitorName(function)
  }

  private fun monitorName(function: KtNamedFunction): String {
    val owner = PsiTreeUtil.getParentOfType(function, KtClassOrObject::class.java)
    val ownerName = owner?.name ?: return containingFileName(function)
    return ownerName
  }

  private fun containingFileName(function: KtNamedFunction): String {
    val file = function.containingFile
    return file.name
  }
}
