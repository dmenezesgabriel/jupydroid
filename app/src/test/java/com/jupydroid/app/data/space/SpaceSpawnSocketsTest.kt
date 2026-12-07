package com.jupydroid.app.data.space

import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * **The sockets of the Spaces that are running, and what a Stop may not do to a Run.**
 *
 * Two claims, both about a name the platform binds once: a departing Space's socket is closed
 * *before* another one opens, and neither a refused open nor a failed close throws out of the
 * collector. The collector runs on `applicationScope` with no supervisor above it, so a throw
 * there is the whole process - which is what `Address already in use` did.
 */
class SpaceSpawnSocketsTest {
  private val events = mutableListOf<String>()
  private val log = RecordingSpaceLifecycleLog()

  @Test
  fun aDepartingSpacesSocketIsClosedBeforeAnotherOpens() = runTest {
    val sockets = sockets()

    sockets.sync(setOf("base"))
    sockets.sync(setOf("thesis"))

    assertEquals(listOf("open:base", "close:base", "open:thesis"), events)
  }

  @Test
  fun oneSocketPerRunningSpaceHoweverOftenItIsAsked() = runTest {
    val sockets = sockets()

    sockets.sync(setOf("base"))
    sockets.sync(setOf("base"))

    assertEquals(listOf("open:base"), events)
  }

  @Test
  fun aRefusedSocketLeavesTheOtherSpacesOpen() = runTest {
    val sockets = SpaceSpawnSockets(open = { id -> refusedFor(id) }, log = log)

    sockets.sync(setOf("base", "thesis"))

    assertEquals(listOf("open:thesis"), events)
    val failures = log.failures
    assertTrue("the opener reports its own refusal: $failures", failures.isEmpty())
  }

  @Test
  fun aSocketThatWillNotOpenIsReportedAndTheOthersStillOpen() = runTest {
    val sockets = SpaceSpawnSockets(open = { id -> explodingFor(id) }, log = log)

    sockets.sync(setOf("base", "thesis"))

    assertEquals(listOf("open:thesis"), events)
    val failure = wordsOf(log)
    assertTrue("the failure must be reported: $failure", failure.contains("base"))
  }

  @Test
  fun aSocketThatWillNotCloseIsReportedAndTheSyncGoesOn() = runTest {
    val sockets = SpaceSpawnSockets(open = { id -> unclosableFor(id) }, log = log)

    sockets.sync(setOf("base"))
    sockets.sync(emptySet())
    sockets.sync(setOf("thesis"))

    assertEquals(listOf("open:base", "open:thesis"), events)
    val failure = wordsOf(log)
    assertTrue("the failed close must be reported: $failure", failure.contains("base"))
  }

  private fun sockets() = SpaceSpawnSockets(open = { id -> opened(id) }, log = log)

  /** The one failure the registry reported, as text - `failures.single()` is two chains. */
  private fun wordsOf(log: RecordingSpaceLifecycleLog): String {
    val failures = log.failures
    return failures.single()
  }

  private fun refusedFor(id: String): SpawnSocket? {
    if (id == "base") return null
    return opened(id)
  }

  private fun explodingFor(id: String): SpawnSocket {
    if (id == "base") error("bind exploded")
    return opened(id)
  }

  private fun unclosableFor(id: String): SpawnSocket {
    if (id == "base") return unclosable(id)
    return opened(id)
  }

  private fun opened(id: String) = FakeSpawnSocket(onClose = { events += "close:$id" }).also { events += "open:$id" }

  private fun unclosable(id: String): SpawnSocket {
    events += "open:$id"
    return FakeSpawnSocket(onClose = { error("close exploded for $id") })
  }

  private class FakeSpawnSocket(private val onClose: () -> Unit) : SpawnSocket {
    override suspend fun close() = onClose()
  }
}
