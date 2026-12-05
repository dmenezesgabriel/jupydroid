package com.jupydroid.callgraph

import org.jetbrains.kotlin.psi.KtCallExpression
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import java.nio.file.Path

// The mechanism the walk stands on (ADR-0184): a standalone Analysis API session over fixture
// sources resolves a call to the declaration it names. A name match would pass here too, so the
// assertion reads the resolved symbol's own PSI, not the callee's text.
class ResolvedCallTest {
  private val fixture =
    Path.of(
      requireNotNull(javaClass.getResource("/cases/TwoCalls.kt")) {
        "cases/TwoCalls.kt is not on the test classpath"
      }.toURI(),
    )

  @Test
  fun aCallResolvesToItsDeclaration() {
    val session = CallGraphSession.over(listOf(fixture.parent))
    val ktFiles = session.ktFiles
    val file = ktFiles.single { ktFile -> ktFile.name == "TwoCalls.kt" }
    val calls = file.collectDescendantsOfType<KtCallExpression>()
    val entryCall = calls.single { call -> calleeText(call) == "middle" }

    val callee = session.resolveCallsite(entryCall)

    assertNotNull("middle() did not resolve", callee)
    val declaration = callee?.psi as? KtNamedFunction
    assertEquals("middle", declaration?.name)
    val declarationFile = declaration?.containingKtFile
    val declarationVirtualFile = declarationFile?.virtualFile
    val declarationPath = declarationVirtualFile?.path
    val fileVirtualFile = file.virtualFile
    assertEquals(fileVirtualFile.path, declarationPath)
  }

  private fun calleeText(call: KtCallExpression): String? {
    val callee = call.calleeExpression ?: return null
    return callee.text
  }
}
