package com.jupydroid.app.data.disk

import com.jupydroid.app.domain.model.incrementedFileName
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption

/**
 * Turns an API path into a file inside [rootDir], and refuses anything that leaves it.
 *
 * Its own object because it is its own subject: jupyter_server keeps the identical split, with
 * `_get_os_path` and the rest of the path handling in `fileio.py` and the operations that use them
 * in `filemanager.py`. Everything here is about *addressing*; nothing here reads or writes.
 *
 * Two questions, because they have two answers (ADR-0206). [fileAt] names an entry and is what a
 * delete or a rename asks; [servedAt] is what a read, a write or a listing asks, and it refuses a
 * path whose target is not inside. A link that points out of the workspace is an entry in it - one
 * the browser lists and the user can remove - while what is behind it is not the workspace's to
 * serve.
 *
 * ```
 * val root = WorkspaceRoot(notebookWorkspace(context))
 * root.fileAt("reports/summary.ipynb")
 * ```
 */
internal class WorkspaceRoot(private val rootDir: File) {
  /**
   * The file [path] **names**, refusing a path whose place in the tree is not inside the workspace.
   *
   * **The parent chain is checked canonically and the final component is kept as named.** The
   * canonical path of a symlink is its **target**, so resolving the last component answers with the
   * tree behind the link - and a delete or a rename built on that would touch the target instead of
   * the link. Both references address a link as a link: jupyter_server joins and `normpath`s
   * without resolving and stats with `os.lstat` (`fileio.py:290-329`), and Winlator checks
   * `isSymlink` before it walks anything (`FileUtils.delete:114-119`). So a link in the workspace is
   * named even when its target is outside, which is what makes it removable; a path *through* that
   * link, and `..` in the final position, are still refused.
   *
   * **The chain is asked first, and that order is the rule.** A parent outside the tree refuses the
   * path whatever the whole of it canonicalises to: `outside/notes.txt` can itself be a link back to
   * a workspace file, and a rule that resolved the whole path first read `escape/notes.txt` as
   * contained - a delete built on it unlinked `outside/notes.txt`.
   *
   * Serving what a path points at is [servedAt]'s question, never this one's.
   */
  fun fileAt(path: String): File {
    val named = File(rootDir, path)
    val canonical = named.canonicalFile
    val container = containerOf(named, canonical)
    require(container != null && isInside(container)) { refusal(path) }
    require(isInside(canonical) || isLink(named)) { refusal(path) }
    return named
  }

  /**
   * The directory [named] sits in, or the workspace itself for the workspace.
   *
   * A name that *is* the workspace has no parent inside the tree, so its container is itself - and
   * that is compared canonically, because the empty path comes back spelled with a trailing
   * separator on the device, which is the same entry.
   */
  private fun containerOf(named: File, canonical: File): File? {
    if (canonical == rootDir.canonicalFile) return canonical
    val parent = named.parentFile
    return parent?.canonicalFile
  }

  /**
   * The file [path] names, refused when **what it resolves to** leaves the workspace.
   *
   * The question a read, a write, a listing, a watch or a search result answers, in the wording
   * `WorkspaceRepositoryContract` uses: a path outside the workspace is "refused rather than
   * served", and that must not depend on the UI never asking. Addressing a link is still allowed
   * ([fileAt]), so an entry that points out can be deleted; following it cannot be.
   */
  fun servedAt(path: String): File {
    val file = fileAt(path)
    require(isInside(file.canonicalFile)) { refusal(path) }
    return file
  }

  /** Present *as named* - a dangling symlink is something, where `File.exists` says it is not. */
  fun isPresent(file: File): Boolean = Files.exists(file.toPath(), LinkOption.NOFOLLOW_LINKS)

  /**
   * A link, whatever it points at - which `File.isDirectory` cannot answer, since it follows.
   *
   * Winlator asks the same question before it walks a directory, and for the same reason: in a
   * tree built out of symlinks, recursing through one deletes something nobody named
   * (`FileUtils.isSymlink:110-112`).
   */
  fun isLink(file: File): Boolean = Files.isSymbolicLink(file.toPath())

  /** A name joined onto the directory holding it, with the root spelled as the empty string. */
  fun pathIn(directory: String, name: String): String = "$directory/$name".takeIf { directory.isNotEmpty() } ?: name

  /**
   * The first name in the server's series that [directory] does not already hold.
   *
   * Here rather than on the repository because it is addressing rather than content - the same
   * line this class already draws - and because `incrementedFileName` is the *domain's* rule for
   * the series; all this adds is the question "is that name taken here", asked with [isPresent]
   * so a dangling link holds the name it sits on.
   */
  fun freeNameIn(directory: String, wanted: String, insert: String = ""): String {
    val parent = servedAt(directory)
    require(parent.isDirectory) { "no directory at '$directory' in the workspace" }
    return incrementedFileName(wanted, insert) { isPresent(File(parent, it)) }
  }

  /** Canonical on both sides, with the separator, so a sibling sharing the prefix is not inside. */
  private fun isInside(canonical: File): Boolean {
    val root = rootDir.canonicalFile
    val rootPath = root.path
    val canonicalPath = canonical.path
    return canonical == root || canonicalPath.startsWith(rootPath + File.separator)
  }

  private fun refusal(path: String): String =
    "path '$path' is outside the workspace; expected a path under '${rootDir.path}' or a link inside it"
}
