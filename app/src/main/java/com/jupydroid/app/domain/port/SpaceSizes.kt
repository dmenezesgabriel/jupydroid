package com.jupydroid.app.domain.port

/**
 * How much disk each Space on this device occupies - what its row weighs, and what a person reads
 * before deciding to delete one.
 *
 * A size is a **reading, not state**: nothing caches it, because the tree changes under any cache -
 * a server appends its log, a kernel writes its scratch, a developer installs a wheel - so a stored
 * number would sit where the delete decision is made. A caller re-reads it when the row appears,
 * and again after an act on that Space.
 *
 * ```
 * spaceSizes.bytesOf("space-1") // 1025418659
 * ```
 */
interface SpaceSizes {
  /**
   * The apparent size of [spaceId]'s tree, in bytes: the sum of `st_size` over every regular file
   * under it, a link weighed as nothing and never followed.
   *
   * Apparent rather than allocated, which is what a `du -b -s` sums and what Winlator's own walk of
   * a container reports at `winlator@fb66541 app/src/main/java/com/winlator/core/FileUtils.java:321-349`.
   * The figure a person wants - what deleting the Space would free - is `st_blocks`', and that walk
   * would need `android.system.Os.stat`, so it could not be tested off a device.
   *
   * @throws IllegalArgumentException when no Space has [spaceId].
   * @throws java.io.IOException when an entry under it cannot be read, in the disk's own words.
   */
  suspend fun bytesOf(spaceId: String): Long
}
