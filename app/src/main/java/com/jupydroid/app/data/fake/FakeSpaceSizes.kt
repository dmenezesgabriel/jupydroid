package com.jupydroid.app.data.fake

import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.port.SpaceSizes

/**
 * Sizes held in memory, per Space id - [com.jupydroid.app.di.AppContainer]'s default, so the home
 * composes on a device where no Space can run. Seeded with base weighing nothing, the state an
 * installed device holds before anything has been read.
 */
class FakeSpaceSizes(private val bytesBySpace: Map<String, Long> = mapOf(BASE_SPACE.id to 0L)) : SpaceSizes {
  override suspend fun bytesOf(spaceId: String): Long = requireNotNull(bytesBySpace[spaceId]) {
    "no Space with id '$spaceId'; expected one of ${bytesBySpace.keys}"
  }
}
