package com.jupydroid.app.ui.editor

import com.jupydroid.app.data.fake.FakeKernelGateway
import com.jupydroid.app.domain.port.KernelGateway
import com.jupydroid.app.domain.port.KernelSession
import com.jupydroid.app.domain.port.StaleKernelSessionException
import kotlinx.coroutines.yield

/**
 * Answers a fixed history, records the tail lengths it was asked for, and can refuse.
 *
 * Shared by [NotebookHistoryTest] and [NotebookHistoryThreadTest] rather than written twice: both
 * need the same recorded tail and the same suspend-then-maybe-throw, and a second copy would drift
 * the moment one of them added a case.
 */
internal class ScriptedHistoryGateway(
  private val recorded: List<String>,
  /** Whether the server behind this session has stopped, as the idle backstop can make it. */
  var stale: Boolean = false,
) : KernelGateway by FakeKernelGateway() {
  val batches = mutableListOf<Int>()

  override suspend fun executionHistory(session: KernelSession, entries: Int): List<String> {
    // Recorded before the refusal, not after: what was *asked for* is what says whether a failed
    // walk was ended or kept, and an ask that throws still says which.
    batches += entries
    // The real one is a websocket round trip and suspends; a double that answered without ever
    // suspending would hide every ordering question these tests have.
    yield()
    if (stale) throw StaleKernelSessionException(session.id)
    return recorded.takeLast(entries)
  }
}
