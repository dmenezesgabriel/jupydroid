package com.jupydroid.app.di

import com.jupydroid.app.data.fake.FakeErrorLogSharer
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** Sharing builds the sharer on the tap that offers the log, not while a launch draws. */
class LazyErrorLogSharerTest {
  @Test
  fun buildingItResolvesNothing() {
    var built = 0

    LazyErrorLogSharer {
      built += 1
      FakeErrorLogSharer()
    }

    assertEquals("the sharer was built while the container was being wired", 0, built)
  }

  @Test
  fun everyShareUsesTheOneSharerTheFirstShareBuilt() = runTest {
    val held = FakeErrorLogSharer()
    var built = 0
    val sharer = LazyErrorLogSharer {
      built += 1
      held
    }

    sharer.share()
    sharer.share()

    assertEquals(1, built)
    assertEquals(2, held.shareCount)
  }
}
