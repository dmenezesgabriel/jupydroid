package com.jupydroid.app.data.space

import java.io.File

/**
 * The device-shared glibc CPython payload every Space binds over its own placeholders: one
 * extracted copy under `spaces/.gnu` instead of a 172 MB copy inside each Space (ADR-0166).
 *
 * The store is a read-only lower layer: proot binds its three payload paths over the Space's
 * empty placeholders, and [readOnlyPaths] names the store to the patched tracer so a guest write
 * fails with `EROFS` instead of leaking into another Space (ADR-0073). Only the app, outside
 * proot, extracts or replaces it.
 *
 * ```
 * SpaceGnuStore.beside(spaceDirIn(spacesDir(context), space.id)).bindArguments()
 * ```
 */
class SpaceGnuStore(val directory: File) {
  /** The payload's interpreter under the store; its presence is what a half extract fails. */
  val interpreter: File get() = File(directory, INTERPRETER_PATH)

  /** The stamp saying which bundled payload version the store holds. */
  val stamp: File get() = File(directory, STAMP_PATH)

  /** Whether a whole payload is on disk to bind into a Space. */
  fun hasPayload(): Boolean = interpreter.isFile

  /** The version this store was extracted from, or null when it carries none. */
  fun installedVersion(): Int? {
    val file = stamp.takeIf { it.isFile } ?: return null
    val text = file.readText()
    val trimmed = text.trim()
    return trimmed.toIntOrNull()
  }

  /** A file at [relative] inside the payload, e.g. the gnu shm-sem interposer. */
  fun file(relative: String): File = File(directory, relative)

  /**
   * The proot `-b` arguments binding this store over a Space's placeholder paths; empty while no
   * payload is on disk, so a Space whose store has not been extracted yet gets today's command.
   */
  fun bindArguments(): List<String> {
    if (!hasPayload()) return emptyList()
    return OVERLAY_PATHS.flatMap { relative ->
      listOf("-b", "${file(relative).path}:/$relative")
    }
  }

  /** The store path the patched tracer keeps read-only for the guest, or null when unbound. */
  fun readOnlyPaths(): String? {
    if (!hasPayload()) return null
    return directory.canonicalPath
  }

  companion object {
    /** Dot-prefixed so the Spaces scan and the backup scope never read it as a Space. */
    const val DIRECTORY_NAME = ".gnu"

    /** Where a running extract waits before its one atomic rename into [DIRECTORY_NAME]. */
    const val STAGING_DIRECTORY_NAME = ".gnu-installing"

    /** The environment variable the patched proot reads its read-only host prefixes from. */
    const val READ_ONLY_PATHS_VARIABLE = "PROOT_RO_PATHS"

    const val STAMP_PATH = ".jupydroid/gnu-version"

    /** The payload's interpreter under the store, matching [GNU_INTERPRETER] inside the guest. */
    val INTERPRETER_PATH = GNU_INTERPRETER.removePrefix("/")

    /** Everything the payload owns inside a Space - what migration replaces with placeholders. */
    val OVERLAY_PATHS = listOf("opt/gnu", "usr/lib/aarch64-linux-gnu", "lib/ld-linux-aarch64.so.1")

    /** The store beside [spaceDir] under the same `spaces` parent. */
    fun beside(spaceDir: File): SpaceGnuStore = SpaceGnuStore(File(spaceDir.parentFile, DIRECTORY_NAME))

    /** The store under [spacesDir]. */
    fun inSpaces(spacesDir: File): SpaceGnuStore = SpaceGnuStore(File(spacesDir, DIRECTORY_NAME))
  }
}

/**
 * The file for [relative] as a Space's processes see it: the Space's own path while a pre-shared
 * payload is still there, else the shared store's copy - null when neither carries it.
 *
 * ```
 * gnuPayloadFile(spaceDir, SpaceKernelSpec.GNU_SHM_SEM_SHIM)?.isFile
 * ```
 */
fun gnuPayloadFile(spaceDir: File, relative: String): File? {
  val local = File(spaceDir, relative)
  if (local.isFile) return local
  val store = SpaceGnuStore.beside(spaceDir)
  val stored = store.file(relative)
  return stored.takeIf { it.isFile }
}
