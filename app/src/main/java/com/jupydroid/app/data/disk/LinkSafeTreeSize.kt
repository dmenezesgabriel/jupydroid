package com.jupydroid.app.data.disk

import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes

/**
 * [root]'s size in apparent bytes - the sum of `st_size` over the regular files under it, one
 * `stat` per file with no process and no text to parse, as Winlator's `FileUtils.getSize` walks a
 * container at `winlator@fb66541 app/src/main/java/com/winlator/core/FileUtils.java:321-349`.
 *
 * A link is weighed as nothing and never walked: without `FOLLOW_LINKS` a link is visited as an
 * entry whose `isRegularFile` is false, so a target outside [root] is neither counted nor read.
 * That is [deleteTreeUnlinkingLinks]'s rule in `app/src/main/java/com/jupydroid/app/data/disk/LinkSafeTreeDeletion.kt`,
 * read the other way - what a delete would leave alone is what a measure must not charge for.
 *
 * Apparent bytes, not allocated blocks: `st_size` is what a `File.length()` reports and what a
 * `du -b -s` sums, where `du -sk` reads the blocks a file occupies (`LinkSafeTreeSizeTest`).
 *
 * ```
 * sizeTreeUnlinkingLinks(File(spacesDir, "base").toPath()) // 1025418659
 * ```
 */
fun sizeTreeUnlinkingLinks(root: Path): Long {
  val visitor = SizeVisitor()
  Files.walkFileTree(root, visitor)
  return visitor.bytes
}

/** Adds each regular file's own `size`, and steps over everything else. */
private class SizeVisitor : SimpleFileVisitor<Path>() {
  var bytes = 0L
    private set

  override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
    if (attrs.isRegularFile) bytes += attrs.size()
    return FileVisitResult.CONTINUE
  }
}
