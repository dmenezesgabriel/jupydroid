package com.jupydroid.callgraph

import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.psi.KtImportDirective
import org.jetbrains.kotlin.psi.KtNameReferenceExpression
import org.jetbrains.kotlin.psi.KtPackageDirective

/**
 * Whether a name reference is code that runs. An import or a package line names a declaration to
 * bring in and reads nothing, so a site whose name matches one — `import
 * androidx.compose.foundation.layout.Box` against a `layout` local — is not accessed by it.
 */
internal object CodeReference {
  fun isCode(reference: KtNameReferenceExpression): Boolean {
    val directive =
      PsiTreeUtil.getParentOfType(reference, KtImportDirective::class.java, KtPackageDirective::class.java)
    return directive == null
  }
}
