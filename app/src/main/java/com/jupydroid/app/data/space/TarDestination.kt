package com.jupydroid.app.data.space

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import java.io.File
import java.io.OutputStream
import java.nio.file.Files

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

private const val OWNER_EXECUTE = 0b001_000_000
