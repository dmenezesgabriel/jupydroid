package com.jupydroid.app.data.space

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import java.io.File

/**
 * What an archive may write where: a name lands inside the root lexically, the directories it
 * passes through land inside it once resolved, and a relative link target stays inside it.
 *
 * The first rule is lexical rather than `canonicalFile`, which resolves the **final** component:
 * on a re-extract that component is the loader link into `nativeLibraryDir` - outside the tree by
 * design, and the very entry the extract means to replace (ADR-0012). The second is what stops a
 * link the archive states from carrying the entry after it out: the host follows that link when
 * the entry is written (ADR-0207).
 *
 * ```
 * val containment = ArchiveContainment(targetDir.canonicalFile)
 * val destination = containment.destinationFor(entry)  // or a refusal naming the entry
 * val target = containment.targetFor(entry)            // or a refusal naming the target
 * ```
 */
internal class ArchiveContainment(root: File) {
  private val rootFile = root.canonicalFile
  private val rootPath = rootFile.toPath()

  /** The file [entry] may be materialised at, refused when its name or its parent chain leaves the root. */
  fun destinationFor(entry: TarArchiveEntry): File = inside(entry.name)

  /** Where an entry's hard link may be copied from: the same containment, asked of its target name. */
  fun sourceFor(entry: TarArchiveEntry): File = inside(entry.linkName)

  /**
   * The target a symlink entry may carry. An absolute one is guest-rooted - proot resolves
   * `/bin/busybox` inside the Space - so it is taken as stated; a relative one is resolved against
   * the entry's own directory and refused when it climbs out of the root.
   */
  fun targetFor(entry: TarArchiveEntry): String {
    val target = entry.linkName
    if (File(target).isAbsolute) return target
    val parent = requireNotNull(inside(entry.name).parentFile) {
      "archive link '${entry.name}' -> '$target' names the root itself, which has no directory to resolve it against"
    }.toPath()
    val unresolved = parent.resolve(target)
    val resolved = unresolved.normalize()
    require(resolved.startsWith(rootPath)) {
      "archive link '${entry.name}' -> '$target' resolves to '$resolved', outside '$rootFile'"
    }
    return target
  }

  /** [name] inside [rootFile], with every directory it passes through resolved inside it. */
  private fun inside(name: String): File {
    val named = rootPath.resolve(name)
    val resolved = named.normalize()
    require(resolved.startsWith(rootPath)) {
      "archive entry '$name' resolves to '$resolved', outside '$rootFile'"
    }
    // The root itself is the destination of a `./` entry, which writes nothing.
    if (resolved == rootPath) return rootFile
    val parent = requireNotNull(resolved.parent) {
      "archive entry '$name' resolves to '$resolved', inside '$rootFile' with no directory to check"
    }
    // The final component is kept as named: it may be the loader link this entry replaces.
    val parentFile = parent.toFile()
    val canonicalParent = parentFile.canonicalFile
    require(isInside(canonicalParent)) {
      "archive entry '$name' passes through '${canonicalParent.path}', outside '$rootFile'"
    }
    return resolved.toFile()
  }

  /** Whether [file] resolved is the root or sits under it - the comparison `Path.startsWith` makes. */
  private fun isInside(file: File): Boolean {
    val root = rootFile.path
    val path = file.path
    return path == root || path.startsWith(root + File.separator)
  }
}
