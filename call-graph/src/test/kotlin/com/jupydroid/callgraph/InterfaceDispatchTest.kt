package com.jupydroid.callgraph

import com.intellij.psi.util.PsiTreeUtil
import org.jetbrains.kotlin.psi.KtClassOrObject
import org.jetbrains.kotlin.psi.KtNamedFunction
import org.jetbrains.kotlin.psi.psiUtil.collectDescendantsOfType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Path

// The resolution semantics this test pins: a call through our own interface resolves to the
// declaration, and the walk expands to every implementation, so the code that actually runs is on
// the graph and a context reaches it.
class InterfaceDispatchTest {
  private val fixture =
    Path.of(
      requireNotNull(javaClass.getResource("/dispatch/Port.kt")) {
        "dispatch/Port.kt is not on the test classpath"
      }.toURI(),
    )

  private val session = CallGraphSession.over(listOf(fixture.parent))

  @Test
  fun aCallThroughAnInterfaceReachesEveryImplementation() {
    val entry = EntryPoint(EntryPointFamily.RECOMPOSITION, "entry", fixture.toString(), 16)

    val result = CallGraphWalk(session).walk(entry)

    val leaves = result.leaves
    assertTrue("the bold implementation's body was not walked: $leaves", leaves.contains("boldLeaf"))
    assertTrue("the plain implementation's body was not walked: $leaves", leaves.contains("plainLeaf"))
    val edges = result.edges
    val renderEdges = edges.count { edge -> renderCalleeOf(edge) }
    assertEquals("the declaration and both overrides: ${result.edges}", 3, renderEdges)
  }

  @Test
  fun aContextPushedThroughAnInterfaceReachesEveryImplementation() {
    val entry = EntryPoint(EntryPointFamily.RECOMPOSITION, "entry", fixture.toString(), 16)

    val contexts = ContextWalk(session).contexts(listOf(entry))

    val bold = contexts[nodeOf("BoldRenderer", "render")]
    val dispatchers = bold?.map { confinement -> confinement.dispatcher }
    assertEquals(
      "the implementation inherits the entry's recomposition context",
      setOf(AccessContext(ContextKind.MAIN, "recomposition")),
      dispatchers?.toSet(),
    )
  }

  private fun renderCalleeOf(edge: CallEdge): Boolean {
    val callee = edge.callee
    return callee.endsWith(":render")
  }

  private fun nodeOf(className: String, functionName: String): String {
    val files = session.ktFiles
    val file = files.single { ktFile -> ktFile.name == "Port.kt" }
    val functions = file.collectDescendantsOfType<KtNamedFunction>()
    val function = functions.single { candidate ->
      val named = candidate.name == functionName
      named && containingClassOf(candidate) == className
    }
    return WalkNodeShape().nodeIdOf(function)
  }

  private fun containingClassOf(function: KtNamedFunction): String? {
    val owner = PsiTreeUtil.getParentOfType(function, KtClassOrObject::class.java)
    return owner?.name
  }
}
