package com.jupydroid.app.data.space

import com.jupydroid.app.data.disk.writeTextAtomically
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The packages a Space's own `etc/apk/world` named that a newly extracted image's world does not:
 * exactly what the first start after an image replacement must re-add (ADR-0231).
 *
 * The record is taken **before** the image's tree is cleared and narrowed **after** the extract, by
 * [aroundImageReplace]. That order is what keeps a bump that dies - no disk, a force-stop - from
 * losing the user's packages: the retried start finds the pre-swap names in the Space's own state
 * and derives the delta against the image it finally extracts.
 *
 * ```
 * apkWorldRecord.aroundImageReplace(spaceDir) { clearImage(); extractor.extract(archive, spaceDir) }
 * ```
 *
 * [ApkWorldRestore] is the other half: it hands the names to apk and calls [remove] for each one
 * apk exited 0 for.
 */
internal class ApkWorldRecord(private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO) {
  /**
   * Runs [replaceImage] with the pending record taken before it and narrowed after it, and returns
   * what [replaceImage] did. A replacement that throws leaves the pre-swap record in place.
   */
  suspend fun <T> aroundImageReplace(spaceDir: File, replaceImage: suspend () -> T): T {
    withContext(ioDispatcher) { capture(spaceDir) }
    val written = replaceImage()
    withContext(ioDispatcher) { narrowToNewImage(spaceDir) }
    return written
  }

  /** The names a completed replacement left for apk to re-add; empty when nothing is pending. */
  suspend fun pending(spaceDir: File): ApkWorld = withContext(ioDispatcher) { readPending(spaceDir) }

  /** Drops [name]: apk has it now, so no later start may ask for it again. */
  suspend fun remove(spaceDir: File, name: String) = withContext(ioDispatcher) {
    writePending(spaceDir, readPending(spaceDir).names - name)
  }

  /** Union, not replace: a bump that arrives before the last restore must keep its names too. */
  private fun capture(spaceDir: File) {
    val installed = readWorld(spaceDir) ?: return
    val pending = readPending(spaceDir).names + installed.names
    writePending(spaceDir, pending)
  }

  /** The new image's packages are the image's, so they leave the record; an empty one goes. */
  private fun narrowToNewImage(spaceDir: File) {
    val image = readWorld(spaceDir) ?: ApkWorld(emptySet())
    val pending = readPending(spaceDir) - image
    writePending(spaceDir, pending.names)
  }

  private fun readWorld(spaceDir: File): ApkWorld? {
    val world = File(spaceDir, WORLD_PATH)
    if (!world.isFile) return null
    return ApkWorld.parse(world.readText())
  }

  private fun readPending(spaceDir: File): ApkWorld {
    val record = File(spaceDir, PENDING_PATH)
    if (!record.isFile) return ApkWorld(emptySet())
    return ApkWorld.parse(record.readText())
  }

  private fun writePending(spaceDir: File, names: Set<String>) {
    val record = File(spaceDir, PENDING_PATH)
    if (names.isEmpty()) {
      record.delete()
      return
    }
    val parent = record.parentFile
    parent?.mkdirs()
    val sorted = names.sorted()
    record.writeTextAtomically(sorted.joinToString("\n", postfix = "\n"))
  }

  private companion object {
    /** apk's own record of what was asked for, shipped inside the image (apk-world(5)). */
    const val WORLD_PATH = "etc/apk/world"

    /** The Space's own record, under state an image replacement keeps (ADR-0231). */
    const val PENDING_PATH = ".jupydroid/apk-restore-pending"
  }
}
