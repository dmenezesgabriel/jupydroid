package com.jupydroid.callgraph

import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtElement
import org.jetbrains.kotlin.psi.KtSuperTypeListEntry

/**
 * The context a platform callback runs on, read from the class that declares it: `BackupAgent` and
 * `FileProvider` callbacks arrive on a binder thread, an `UncaughtExceptionHandler` on the thread
 * that is crashing, and every other external contract — `Activity`, `Comparable`, `Runnable` — on
 * the main thread.
 */
internal class CallbackContext {
  fun of(root: KtElement): AccessContext {
    val owner = PsiTreeUtil.getParentOfType(root, KtClassOrObject::class.java)
    val entries = owner?.getSuperTypeListEntries()
    val names = namesOf(entries.orEmpty())
    val thread = threadOf(names) ?: return AccessContext(ContextKind.MAIN, "platform callback")
    return AccessContext(ContextKind.THREAD, thread)
  }

  private fun namesOf(entries: List<KtSuperTypeListEntry>): List<String> =
    entries.mapNotNull { entry -> SourceShape.simpleTypeName(entry) }

  private fun threadOf(names: List<String>): String? = binderThread(names) ?: crashingThread(names)

  private fun binderThread(names: List<String>): String? {
    if (names.none { name -> name in binderCallbacks }) return null
    return "binder"
  }

  private fun crashingThread(names: List<String>): String? {
    if (names.none { name -> name in crashingCallbacks }) return null
    return "crashing thread"
  }

  private val binderCallbacks = setOf("BackupAgent", "FileProvider")

  private val crashingCallbacks = setOf("UncaughtExceptionHandler")
}
