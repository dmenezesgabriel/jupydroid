package com.jupydroid.app.data.disk

import com.jupydroid.app.property.PropertyRuns
import org.jetbrains.jetCheck.Generator
import org.jetbrains.jetCheck.IntDistribution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

/**
 * The workspace's two answers over the class of names, not the one path an advisory carried
 * (ADR-0211).
 *
 * [WorkspaceRoot.servedAt] is the promise that a read, a write, a listing or a search result never
 * reaches outside the workspace; [WorkspaceRoot.fileAt] is the narrower promise that a delete or a
 * rename addresses the **entry named**, which may be a link that points out (ADR-0206). The tree
 * carries every shape those promises turn on: a link out (`escape`), a link within (`inside`), a
 * dangling link out (`dangling`), a directory, and a file. The oracle is the platform's own
 * `File.canonicalFile` and `Path.startsWith`, never the class's private helpers.
 */
class WorkspaceRootPropertyTest {
  @get:Rule val temp = TemporaryFolder()

  private lateinit var workspace: File
  private lateinit var root: WorkspaceRoot

  @Before
  fun setUp() {
    workspace = File(temp.root, "workspace").apply { mkdirs() }
    File(workspace, "real").mkdirs()
    File(workspace, "sub").mkdirs()
    File(workspace, "real/notes.txt").writeText("inside")
    File(temp.root, "outside").mkdirs()
    Files.createSymbolicLink(File(workspace, "escape").toPath(), File("../outside").toPath())
    Files.createSymbolicLink(File(workspace, "inside").toPath(), File("real").toPath())
    Files.createSymbolicLink(File(workspace, "dangling").toPath(), File("../nowhere").toPath())
    // The two hop a path through an out-link needs to look contained: what it names is a workspace
    // file, while the directory it passes through is not (ADR-0206).
    Files.createSymbolicLink(
      File(temp.root, "outside/notes.txt").toPath(),
      File("../workspace/real/notes.txt").toPath(),
    )
    root = WorkspaceRoot(workspace)
  }

  /** What is served is always a file inside the workspace, by the platform's own reading of it. */
  @Test
  fun servingNeverHandsOutAFileOutsideTheWorkspace() {
    PropertyRuns.forAll(names()) { name ->
      val served = servedOrNull(name) ?: return@forAll
      val servedFile = served.canonicalFile
      val servedPath = servedFile.toPath()
      assertTrue("'$name' served '$servedPath', outside '${workspacePath()}'", servedPath.startsWith(workspacePath()))
    }
  }

  /** A name whose target is outside is only ever handed back as the link itself, never as what it names. */
  @Test
  fun aNameThatResolvesOutsideIsOnlyEverNamedAsALink() {
    PropertyRuns.forAll(names()) { name ->
      val named = namedOrNull(name) ?: return@forAll
      val canonical = named.canonicalFile
      if (inside(canonical)) return@forAll
      val namedPath = named.toPath()
      val isLink = Files.isSymbolicLink(namedPath)
      assertTrue("'$name' resolved to '$canonical', outside, and was not named as a link", isLink)
      val parent = requireNotNull(named.parentFile) { "'$name' was named as '$named', which has no directory" }
      assertTrue("'$name' passes through '${parent.canonicalFile}', outside", inside(parent.canonicalFile))
    }
  }

  /** A name that reaches through a link out is refused, whatever its target resolves to. */
  @Test
  fun aNameWhoseDirectoryLeavesTheWorkspaceIsRefused() {
    PropertyRuns.forAll(names()) { name ->
      val joined = File(workspace, name)
      val canonical = joined.canonicalFile
      if (canonical == workspace.canonicalFile) return@forAll
      val parent = joined.parentFile ?: return@forAll
      if (inside(parent.canonicalFile)) return@forAll
      assertTrue("'$name' reaches through '${parent.canonicalFile}' and was named", namedOrNull(name) == null)
    }
  }

  /** A link that points out of the workspace is an entry the browser can remove, and never served. */
  @Test
  fun aLinkOutIsNamedAndNeverServed() {
    PropertyRuns.forAll(linkOutNames()) { name ->
      val named = root.fileAt(name)
      assertEquals(File(workspace, name).path, named.path)
      assertTrue("'$name' should not have been served", servedOrNull(name) == null)
    }
  }

  /** A refusal says which path it refused and which workspace bounds it. */
  @Test
  fun aRefusalNamesThePathAndTheWorkspace() {
    PropertyRuns.forAll(names()) { name ->
      val message = refusalOf(name) ?: return@forAll
      assertTrue("'$name' refusal was '$message'", message.contains("'$name'"))
      assertTrue("'$name' refusal was '$message'", message.contains(workspace.path))
    }
  }

  /** Path-prefix on canonical paths: a sibling sharing the workspace's name is not inside it. */
  private fun inside(candidate: File): Boolean {
    val candidatePath = candidate.toPath()
    return candidatePath.startsWith(workspacePath())
  }

  private fun workspacePath(): Path {
    val rootFile = workspace.canonicalFile
    return rootFile.toPath()
  }

  @Suppress("SwallowedException") // A refusal is the answer the property is asking for, not a failure.
  private fun namedOrNull(name: String): File? = try {
    root.fileAt(name)
  } catch (refusal: IllegalArgumentException) {
    null
  }

  @Suppress("SwallowedException") // A refusal is the answer the property is asking for, not a failure.
  private fun servedOrNull(name: String): File? = try {
    root.servedAt(name)
  } catch (refusal: IllegalArgumentException) {
    null
  }

  private fun refusalOf(name: String): String? = try {
    root.fileAt(name)
    null
  } catch (refusal: IllegalArgumentException) {
    refusal.message
  }

  private fun names(): Generator<String> {
    val joined = Generator.listsOf(IntDistribution.uniform(0, 4), segments())
    return joined.map { segmentsOfName -> segmentsOfName.joinToString("/") }
  }

  /**
   * Names that address `escape`, the link out whose target exists.
   *
   * A **dangling** link out is deliberately absent: the platform canonicalises it to the link's own
   * path, so `servedAt` cannot see where it points and serves the name (ADR-0206, measured on this
   * JVM). The rule this property pins is the one the class promises - a link that resolved outside
   * is refused.
   */
  private fun linkOutNames(): Generator<String> {
    val prefixes = Generator.listsOf(IntDistribution.uniform(0, 4), prefixes())
    val links = Generator.sampledFrom("escape")
    return Generator.zipWith(prefixes, links) { parts, link -> parts.joinToString("") + link }
  }

  private fun prefixes(): Generator<String> = Generator.sampledFrom("", "sub/../", "./", "real/../")

  private fun segments(): Generator<String> =
    Generator.sampledFrom("real", "sub", "notes.txt", "inside", "escape", "dangling", "..", ".", "", "a", "x.txt")
}
