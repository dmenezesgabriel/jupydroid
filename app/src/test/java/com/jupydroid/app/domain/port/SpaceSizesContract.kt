package com.jupydroid.app.domain.port

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What every [SpaceSizes] must answer, run against the fake and the disk adapter alike so a
 * ViewModel test against the fake cannot pass on a behaviour no real Space has.
 */
abstract class SpaceSizesContract {
  /** An implementation holding one Space, [EMPTY_SPACE_ID], whose tree weighs [bytes]. */
  protected abstract fun sizesHolding(bytes: Long): SpaceSizes

  @Test
  fun bytesOf_aSpaceWithNothingInItIsZero() = runTest {
    assertEquals(0L, sizesHolding(0).bytesOf(EMPTY_SPACE_ID))
  }

  @Test
  fun bytesOf_answersTheWeightOfTheSpacesTree() = runTest {
    assertEquals(4096L, sizesHolding(4096).bytesOf(EMPTY_SPACE_ID))
  }

  @Test
  fun bytesOf_ofAnUnknownSpaceIsRefusedNamingIt() = runTest {
    val refusal = runCatching { sizesHolding(0).bytesOf("space-404") }.exceptionOrNull()

    assertTrue("expected IllegalArgumentException, was $refusal", refusal is IllegalArgumentException)
    val message = refusal?.message
    assertTrue("message must name space-404, was '$message'", message != null && message.contains("space-404"))
  }

  protected companion object {
    const val EMPTY_SPACE_ID = "space-1"
  }
}
