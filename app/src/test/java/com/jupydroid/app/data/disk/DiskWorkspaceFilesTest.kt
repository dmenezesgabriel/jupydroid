package com.jupydroid.app.data.disk

import com.jupydroid.app.domain.port.WorkspaceFiles
import com.jupydroid.app.domain.port.WorkspaceFilesContract
import com.jupydroid.app.domain.port.WorkspaceRepository
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

/** The disk's file acts owe the port's contract, plus what only a real filesystem can be asked: links. */
class DiskWorkspaceFilesTest : WorkspaceFilesContract() {
  @get:Rule val temp = TemporaryFolder()

  override fun files(): WorkspaceFiles = DiskWorkspaceFiles(temp.root)

  override fun repository(): WorkspaceRepository = DiskWorkspaceRepository(temp.root)

  override fun given(vararg paths: String) {
    paths.forEach { path ->
      val file = File(temp.root, path)
      val directory = file.parentFile
      directory?.mkdirs()
      when (path.endsWith("/")) {
        true -> file.mkdirs()
        false -> file.writeText("x")
      }
    }
  }

  /**
   * Renaming a symlink moves **the link**, and leaves what it points at exactly where it was.
   *
   * The workspace lives inside the rootfs, so this is not a hypothetical shape. Both references
   * address a link as a link: jupyter_server joins and `normpath`s without resolving and stats
   * with `os.lstat` (`fileio.py:290-329`, `utils.py:153-162`), and Winlator checks `isSymlink`
   * before it ever walks a directory (`FileUtils.delete:114-119`).
   *
   * `resolve` canonicalises - which is right for refusing an escape and wrong for *acting*, since
   * the canonical path of a link is its target. Moving the target instead of the link is the same
   * defect as `TarZstdExtractor` writing through the stale loader symlink, which crash-looped the
   * app.
   */
  @Test
  fun renamingASymlinkMovesTheLinkAndNotItsTarget() = runTest {
    given("real/inside.txt")
    Files.createSymbolicLink(File(temp.root, "link").toPath(), File(temp.root, "real").toPath())
    val repository = repository()

    files().rename("link", "renamed-link")

    assertTrue("the link should have moved", Files.isSymbolicLink(File(temp.root, "renamed-link").toPath()))
    assertTrue("the target must not have moved", File(temp.root, "real/inside.txt").exists())
    assertEquals(listOf("inside.txt"), repository.list("renamed-link").map { it.name })
  }

  /**
   * Deleting a symlink unlinks **the link**, and what it points at stays - even a full directory.
   *
   * This is the one case where following the link would destroy a tree nobody asked about, and it
   * is why Winlator guards its own recursion with `isSymlink` before `delete` (`FileUtils:114-119`)
   * in a rootfs built out of links. Note it also passes the "not empty" rule for the right reason:
   * a link is not a directory, so there is nothing in it to refuse.
   */
  @Test
  fun deletingASymlinkUnlinksItAndLeavesItsTarget() = runTest {
    given("real/inside.txt")
    Files.createSymbolicLink(File(temp.root, "link").toPath(), File(temp.root, "real").toPath())
    val repository = repository()

    files().delete("link")

    assertEquals(listOf("real"), repository.list("").map { it.name })
    assertTrue("the target must survive", File(temp.root, "real/inside.txt").exists())
  }

  /**
   * A link that points **out** of the workspace is still a link in it, so it can be unlinked.
   *
   * The containment check must not decide this: a delete addresses the entry the list showed, and
   * a link whose target is outside still holds a name inside. Refusing it left the Explorer with a
   * row nobody could remove, which is the defect this test pins.
   */
  @Test
  fun deletingASymlinkThatLeavesTheWorkspaceUnlinksItAndLeavesItsTarget() = runTest {
    val workspace = File(temp.root, "workspace").apply { mkdirs() }
    val precious = File(temp.root, "outside/precious.txt")
    val parent = precious.parentFile
    parent?.mkdirs()
    precious.writeText("keep me")
    Files.createSymbolicLink(File(workspace, "escape").toPath(), File("../outside").toPath())

    DiskWorkspaceFiles(workspace).delete("escape")

    assertFalse("the link should be gone", File(workspace, "escape").exists())
    assertEquals("the target must survive", "keep me", File(temp.root, "outside/precious.txt").readText())
  }

  /** The same, for the other act that names a link rather than what is behind it. */
  @Test
  fun renamingASymlinkThatLeavesTheWorkspaceMovesTheLink() = runTest {
    val workspace = File(temp.root, "workspace").apply { mkdirs() }
    val precious = File(temp.root, "outside/precious.txt")
    val parent = precious.parentFile
    parent?.mkdirs()
    precious.writeText("keep me")
    Files.createSymbolicLink(File(workspace, "escape").toPath(), File("../outside").toPath())

    DiskWorkspaceFiles(workspace).rename("escape", "renamed")

    assertTrue("the link should have moved", Files.isSymbolicLink(File(workspace, "renamed").toPath()))
    assertFalse("the old name should be free", File(workspace, "escape").exists())
    assertEquals("keep me", File(temp.root, "outside/precious.txt").readText())
  }

  /**
   * A path through a link out of the workspace is refused by the acts that address it, so nothing
   * outside can be deleted through one - even when the far end points back inside.
   *
   * The whole path canonicalised reads as a workspace file here, which is why the containment rule
   * is about the parent chain: `workspace/escape` is `outside`, so the name has no place in this
   * tree whatever its target happens to be. A delete that followed it unlinked `outside/precious`.
   */
  @Test
  fun deletingAFileBehindALinkOutIsRefusedAndLeavesIt() = runTest {
    val workspace = File(temp.root, "workspace").apply { mkdirs() }
    File(workspace, "real.txt").writeText("inside")
    val precious = File(temp.root, "outside/precious.txt")
    val parent = precious.parentFile
    parent?.mkdirs()
    Files.createSymbolicLink(precious.toPath(), File("../workspace/real.txt").toPath())
    Files.createSymbolicLink(File(workspace, "escape").toPath(), File("../outside").toPath())

    val refused = runCatching { DiskWorkspaceFiles(workspace).delete("escape/precious.txt") }

    assertTrue("outside/precious.txt must survive", Files.isSymbolicLink(precious.toPath()))
    val failure = refused.exceptionOrNull()
    assertTrue("expected a refusal, got $failure", failure is IllegalArgumentException)
  }

  /**
   * A dangling link holds its name, so a creation beside it takes the next one.
   *
   * `freeNameIn` asked `exists`, which follows the link and answers "free" for a name that is not;
   * `createNewFile` then refused the symlink and reported a file it never made. The name the server
   * would hand out is `untitled1.py`, and the link stays exactly as it was.
   */
  @Test
  fun aDanglingLinkHoldsTheNameACreationWouldTake() = runTest {
    Files.createSymbolicLink(File(temp.root, "untitled.py").toPath(), File("nowhere.py").toPath())

    val created = files().createFile("", "py")

    assertEquals("untitled1.py", created)
    assertTrue("the broken link must still be there", Files.isSymbolicLink(File(temp.root, "untitled.py").toPath()))
    assertTrue("the new file must be a file", File(temp.root, "untitled1.py").isFile)
    assertFalse("nothing may be created behind the link", File(temp.root, "nowhere.py").exists())
  }
}
