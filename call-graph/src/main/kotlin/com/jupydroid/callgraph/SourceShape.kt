package com.jupydroid.callgraph

import com.intellij.psi.PsiElement
import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.lexer.KtTokens
import org.jetbrains.kotlin.psi.KtAnnotationEntry
import org.jetbrains.kotlin.psi.KtClass
import org.jetbrains.kotlin.psi.KtFile
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.KtSuperTypeListEntry
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType

/**
 * The shape predicates the census's families share: a supertype's simple name, an annotation's
 * short name, whether a class is a ViewModel, and whether a declaration is public.
 */
internal object SourceShape {
  /** `Comparable<PlatformEntry>` → `Comparable`; `androidx.lifecycle.ViewModel` → `ViewModel`. */
  fun simpleTypeName(entry: KtSuperTypeListEntry): String? {
    val reference = entry.typeReference ?: return null
    val text = reference.text
    val withoutArguments = text.substringBefore('<')
    return withoutArguments.substringAfterLast('.')
  }

  fun hasAnnotation(function: KtNamedFunction, shortName: String): Boolean {
    val annotations = function.annotationEntries
    return annotations.any { entry -> annotationName(entry) == shortName }
  }

  private fun annotationName(entry: KtAnnotationEntry): String? {
    val name = entry.shortName ?: return null
    return name.asString()
  }

  fun isInsideComposable(element: PsiElement): Boolean {
    val function = PsiTreeUtil.getParentOfType(element, KtNamedFunction::class.java) ?: return false
    return hasAnnotation(function, "Composable")
  }

  fun isViewModel(owner: KtClass): Boolean {
    val entries = owner.getSuperTypeListEntries()
    return entries.any { entry -> isViewModelEntry(entry) }
  }

  private fun isViewModelEntry(entry: KtSuperTypeListEntry): Boolean {
    val name = simpleTypeName(entry) ?: return false
    return name.endsWith("ViewModel")
  }

  fun isNonPublic(function: KtNamedFunction): Boolean = function.hasModifier(KtTokens.PRIVATE_KEYWORD) ||
    function.hasModifier(KtTokens.INTERNAL_KEYWORD) ||
    function.hasModifier(KtTokens.PROTECTED_KEYWORD)

  fun classNamesDeclaredIn(files: List<KtFile>): Set<String> {
    val classes = files.flatMap { file -> file.collectDescendantsOfType<KtClass>() }
    val names = classes.mapNotNull { ktClass -> ktClass.name }
    return names.toSet()
  }
}

/** Where a declaration is written: its file path and 1-based line, shared by every family. */
internal object SourceLocations {
  fun pathOf(element: PsiElement): String {
    val file = element.containingFile
    val virtualFile = file.virtualFile
    return virtualFile.path
  }

  fun lineOf(element: PsiElement): Int {
    val file = element.containingFile
    val viewProvider = file.viewProvider
    val document = viewProvider.document ?: return 0
    return document.getLineNumber(element.textOffset) + 1
  }

  fun declarationName(function: KtNamedFunction): String {
    val owner = PsiTreeUtil.getParentOfType(function, KtClass::class.java)
    val ownerName = owner?.name ?: return function.name ?: "<anonymous>"
    return "$ownerName.${function.name}"
  }

  fun enclosingFunctionName(element: PsiElement): String {
    val function = PsiTreeUtil.getParentOfType(element, KtNamedFunction::class.java) ?: return "<top level>"
    return declarationName(function)
  }
}
