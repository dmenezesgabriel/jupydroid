package com.jupydroid.app.data.disk

import com.jupydroid.app.data.space.spaceDirIn
import com.jupydroid.app.domain.port.SpaceSizes
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * A Space's weight, summed off its directory tree on every call - the image, the workspace and the
 * scratch are one tree under `files/spaces/<id>`, so one walk answers all three at once and no
 * figure has to be added up by a caller.
 *
 * Off the caller's thread: base's tree is 41,900 regular files, so this is one `stat` per file
 * rather than a listing, and the walk is `sizeTreeUnlinkingLinks`'s
 * (`app/src/main/java/com/jupydroid/app/data/disk/LinkSafeTreeSize.kt`).
 *
 * ```
 * DiskSpaceSizes(spacesDir(context), Dispatchers.IO).bytesOf("space-1")
 * ```
 */
class DiskSpaceSizes(private val spacesDir: File, private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO) :
  SpaceSizes {
  override suspend fun bytesOf(spaceId: String): Long = withContext(ioDispatcher) {
    val spaceDir = spaceDirIn(spacesDir, spaceId)
    require(spaceDir.isDirectory) { "no Space with id '$spaceId'; expected a directory at '$spaceDir'" }
    sizeTreeUnlinkingLinks(spaceDir.toPath())
  }
}
