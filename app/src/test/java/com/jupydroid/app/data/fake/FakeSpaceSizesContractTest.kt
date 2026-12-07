package com.jupydroid.app.data.fake

import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.port.SpaceSizes
import com.jupydroid.app.domain.port.SpaceSizesContract
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** The fake against the contract every [SpaceSizes] answers, and the default a device with no Space reads. */
class FakeSpaceSizesContractTest : SpaceSizesContract() {
  override fun sizesHolding(bytes: Long): SpaceSizes = FakeSpaceSizes(mapOf(EMPTY_SPACE_ID to bytes))

  @Test
  fun aFakeWithNoSeeding_holdsBaseWeighingNothing() = runTest {
    assertEquals(0L, FakeSpaceSizes().bytesOf(BASE_SPACE.id))
  }
}
