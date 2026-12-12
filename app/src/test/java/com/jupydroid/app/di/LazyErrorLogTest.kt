package com.jupydroid.app.di

import com.jupydroid.app.data.fake.FakeErrorLog
import com.jupydroid.app.domain.model.ErrorLogEntry
import com.jupydroid.app.domain.model.ErrorLogKind
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The log is built by the call that needs it, never while the container is being wired: its
 * directory on external storage is created by asking the platform for it.
 */
class LazyErrorLogTest {
  private val entry = ErrorLogEntry(timestampMillis = 1, kind = ErrorLogKind.ERROR, message = "refused")

  @Test
  fun buildingItResolvesNothing() {
    var built = 0

    LazyErrorLog {
      built += 1
      FakeErrorLog()
    }

    assertEquals("the log was built while the container was being wired", 0, built)
  }

  @Test
  fun theFirstWriteBuildsOneLogAndTheWritesAfterItReuseIt() = runTest {
    val held = FakeErrorLog()
    var built = 0
    val log = LazyErrorLog {
      built += 1
      held
    }

    log.append(entry)
    log.append(entry)

    val entries = held.entries

    assertEquals(1, built)
    assertEquals(2, entries.size)
  }

  @Test
  fun aReadThatComesFirstBuildsOneLogTheWritesThenReuse() = runTest {
    val held = FakeErrorLog()
    var built = 0
    val log = LazyErrorLog {
      built += 1
      held
    }

    log.summary()
    log.clear()
    log.prune()

    assertEquals(1, built)
  }
}
