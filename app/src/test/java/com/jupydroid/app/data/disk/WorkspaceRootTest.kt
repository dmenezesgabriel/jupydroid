package com.jupydroid.app.data.disk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

/**
 * The two questions a workspace path answers, and the names a directory offers.
 *
 * A link that points out of the workspace is the case both questions exist for: the entry is in
 * the workspace and can be removed, while what it points at is not the workspace's to serve. All
 * of it is filesystem behaviour, so a real temporary tree is the fixture - a fake would decide the
 * answer itself.
 */
class WorkspaceRootTest {
  @get:Rule val temp = TemporaryFolder()

  private lateinit var workspace: File
  private lateinit var outside: File
  private lateinit var root: WorkspaceRoot

  @Before
  fun setUp() {
    workspace = File(temp.root, "workspace").apply { mkdirs() }
    outside = File(temp.root, "outside").apply { mkdirs() }
    root = WorkspaceRoot(workspace)
  }

  @Test
  fun theRootAndANewNameAreNamed() {
    val theRoot = root.fileAt("")
    val fresh = root.fileAt("fresh.txt")

    assertEquals(workspace.path, theRoot.path)
    assertEquals(File(workspace, "fresh.txt").path, fresh.path)
  }

  /**
   * `..` is refused in the final position too, which is the case a parent-chain-only rule misses:
   * the parent of `workspace/..` is the workspace itself, so it would read as contained.
   */
  @Test
  fun aPathClimbingOutIsRefusedInTheFinalComponentToo() {
    listOf("..", "../..", "sub/../../x").forEach { path ->
      assertThrows("'$path' should have been refused", IllegalArgumentException::class.java) { root.fileAt(path) }
    }
  }

  /** A link out of the workspace is still a name in it, so the act that addresses the link gets it. */
  @Test
  fun aLinkLeavingTheWorkspaceIsNamedAsTheLink() {
    Files.createSymbolicLink(File(workspace, "escape").toPath(), File("../outside").toPath())
    val named = root.fileAt("escape")

    assertEquals(File(workspace, "escape").path, named.path)
    assertTrue(Files.isSymbolicLink(File(workspace, "escape").toPath()))
  }

  /** Everything *through* that link is a different path, and is outside the workspace. */
  @Test
  fun aPathThroughALinkLeavingTheWorkspaceIsRefused() {
    Files.createSymbolicLink(File(workspace, "escape").toPath(), File("../outside").toPath())

    assertThrows(IllegalArgumentException::class.java) { root.fileAt("escape/notes.txt") }
  }

  @Test
  fun servingALinkThatLeavesTheWorkspaceIsRefused() {
    Files.createSymbolicLink(File(workspace, "escape").toPath(), File("../outside").toPath())

    assertThrows(IllegalArgumentException::class.java) { root.servedAt("escape") }
  }

  /** A link whose target stays inside is followed, which is the behaviour reads already had. */
  @Test
  fun servingALinkThatStaysInsideFollowsIt() {
    File(workspace, "real").mkdirs()
    File(workspace, "real/notes.txt").writeText("x")
    Files.createSymbolicLink(File(workspace, "link").toPath(), File(workspace, "real").toPath())
    val served = root.servedAt("link/notes.txt")

    assertEquals(File(workspace, "link/notes.txt").path, served.path)
  }

  /** The name a dangling link sits on is taken: `exists` follows the link and says otherwise. */
  @Test
  fun aDanglingLinkHoldsItsName() {
    Files.createSymbolicLink(File(workspace, "untitled.txt").toPath(), File("nowhere").toPath())

    assertEquals("untitled1.txt", root.freeNameIn("", "untitled.txt"))
  }
}
