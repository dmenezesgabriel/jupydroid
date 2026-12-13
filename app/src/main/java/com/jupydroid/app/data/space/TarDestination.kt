package com.jupydroid.app.data.space

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import java.io.File
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.Path

/**
 * How one archive entry lands on disk under the Space's root: the three shapes a tree carries
 * (a directory, a link, a file), each replacing what a previous install left at that name.
 *
 * These are [TarEntryWriter]'s own primitives, kept out of the class so that the writer reads as
 * the one loop that applies an archive's entries and not as a catalogue of file API calls.
 */

/** Owner only: a Space's files belong to the app's one uid, so group and other bits mean nothing. */
internal fun File.keepExecutableBit(entry: TarArchiveEntry) {
  if (entry.mode and OWNER_EXECUTE != 0) setExecutable(true, true)
}

/**
 * The archive's own second, restored after the bytes are written.
 *
 * CPython validates a timestamp `__pycache__` entry against its source's mtime and a second's
 * difference is a mismatch (PEP 552, https://peps.python.org/pep-0552/). An extract that stamps
 * every file with its own time therefore invalidates every cache the image ships, and each import
 * recompiles its source instead of loading it - a Space's boot does that for the whole of
 * `jupyter_server` and its extensions.
 */
internal fun File.keepModificationTime(entry: TarArchiveEntry) {
  val modified = entry.lastModifiedDate ?: return
  setLastModified(modified.time)
}

internal fun File.openReplacing(): OutputStream {
  parentFile?.mkdirs()
  // Replace, never write through: on a re-extract this entry may be the loader symlink
  // into nativeLibraryDir, which an app update has just left dangling. Opening that for
  // write follows the link and fails with ENOENT.
  delete()
  return outputStream()
}

// java.nio rather than android.system.Os: identical behaviour, available since
// API 26 (we require 32), and it runs in plain JVM unit tests.
internal fun File.linkTo(linkName: String): Boolean {
  parentFile?.mkdirs()
  delete() // re-running the install must not fail on an existing link
  Files.createSymbolicLink(toPath(), File(linkName).toPath())
  return true
}

internal fun File.copyFrom(source: File): Boolean {
  parentFile?.mkdirs()
  source.copyTo(this, overwrite = true)
  return true
}

/**
 * The directories one extract made, whichever writer made one. It is what a directory entry's count
 * reads: the entry is written by the extract if the extract is what created the directory, and not
 * when it was already on disk - and neither answer may depend on which writer ran first.
 *
 * A claim is recorded before the directory is made, so a writer that sees the directory on disk can
 * never see it unrecorded: the answer is the same whichever writer reaches a name first. The
 * creation itself runs outside the lock, so a slow filesystem call never holds another writer up.
 *
 * ```
 * val made = CreatedDirectories()
 * File(root, "usr/bin").ensureDirectoryInside(root, made)  // made and recorded when absent
 * made.holds(File(root, "usr/bin"))                        // true
 * ```
 */
internal class CreatedDirectories(private val createDirectory: (File) -> Unit = { directory -> directory.mkdirs() }) {
  private val lock = Any()
  private val paths = mutableSetOf<String>()

  /** Makes [directory] and answers whether this extract is what made it, whichever writer asked. */
  fun claimAndMake(directory: File): Boolean {
    synchronized(lock) {
      if (directory.isDirectory) return paths.contains(directory.path)
      paths.add(directory.path)
    }
    createDirectory(directory)
    check(directory.isDirectory) {
      "'${directory.path}' could not be made; expected a writable path or an in-root link to a directory"
    }
    return true
  }

  fun holds(directory: File): Boolean = synchronized(lock) { paths.contains(directory.path) }
}

/**
 * Makes [this] a directory, creating through an in-root link whose target is not there yet.
 *
 * Another writer owns the directory a link points into, and may not have applied it when an entry
 * written through the link arrives: `usr/lib2 -> ../usr/lib` is in the image before the archive
 * states `usr/lib`, so waiting for the link alone leaves the entry a missing parent (ADR-0237).
 * The entry makes every directory on its resolved path itself instead, so no entry ever meets a
 * missing parent, whichever writer owns which name, and records each one in [made].
 *
 * ```
 * File(root, "usr/lib2/moved").parentFile.ensureDirectoryInside(root, made)
 * ```
 */
internal fun File.ensureDirectoryInside(root: File, made: CreatedDirectories) {
  if (isDirectory) return
  var directory = root
  for (name in namesBelow(root)) {
    directory = directory.stepInto(name, root, made)
  }
  check(directory.isDirectory) {
    "'$path' needs '$directory' to be a directory; expected a name a directory or an in-root link can be made at"
  }
}

/** [this]'s path below [root], as the components a walk applies in order. */
private fun File.namesBelow(root: File): List<String> {
  val below = path.removePrefix(root.path)
  val parts = below.split(File.separatorChar)
  return parts.filter { it.isNotEmpty() }
}

/** One component of the walk: a directory, a link followed to its target, or one just made. */
private fun File.stepInto(name: String, root: File, made: CreatedDirectories): File {
  val next = File(this, name)
  val link = symbolicTarget(next) ?: return next.madeDirectory(made)
  val resolved = link.takeIf { it.isAbsolute } ?: toPath().resolve(link)
  val normalized = resolved.normalize()
  require(isInside(normalized, root)) {
    "archive path through '${next.path}' resolves to '$normalized', outside '$root'"
  }
  val target = normalized.toFile()
  return target.madeDirectory(made)
}

/** What a name points at when it is a link, and nothing when it is not one or is not there. */
private fun symbolicTarget(file: File): Path? {
  val path = file.toPath()
  if (!Files.isSymbolicLink(path)) return null
  return Files.readSymbolicLink(path)
}

private fun File.madeDirectory(made: CreatedDirectories): File {
  made.claimAndMake(this)
  return this
}

private fun isInside(path: Path, root: File): Boolean {
  val rootPath = root.toPath()
  return path.startsWith(rootPath)
}

private const val OWNER_EXECUTE = 0b001_000_000
