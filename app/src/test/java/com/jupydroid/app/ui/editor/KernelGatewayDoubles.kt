@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.editor

import com.jupydroid.app.data.fake.FakeKernelGateway
import com.jupydroid.app.domain.model.CellOutput
import com.jupydroid.app.domain.model.KernelInputRequest
import com.jupydroid.app.domain.model.Space
import com.jupydroid.app.domain.model.StreamName
import com.jupydroid.app.domain.port.KernelChoice
import com.jupydroid.app.domain.port.KernelEvent
import com.jupydroid.app.domain.port.KernelGateway
import com.jupydroid.app.domain.port.KernelSession
import com.jupydroid.app.domain.port.SessionType
import com.jupydroid.app.domain.port.StaleKernelSessionException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

// The kernel gateways the editor suites script: what the editor executed, what a connect was asked
// for, and the two refusals - an ask that has to be repeated, and one that never answers.

/** Records what the editor asked of a kernel, and can make a cell raise on demand. */
internal class RecordingKernelGateway(
  private val raiseOn: String? = null,
  private val runsUntilInterrupted: Boolean = false,
  private val interruptFailure: Throwable? = null,
  private val delegate: KernelGateway = FakeKernelGateway(),
) : KernelGateway by delegate {
  val executed = mutableListOf<String>()
  var interruptCount = 0
    private set

  /** How many times a fresh kernel was actually asked for - what tells attaching apart from connecting. */
  var connectCount = 0
    private set

  /** The document paths each connect was asked for, in order - the cwd a kernel was born in. */
  val connectedPaths = mutableListOf<String>()

  /** The [SessionType] each connect declared - what the session POST would carry as `type`. */
  val connectedSessionTypes = mutableListOf<SessionType?>()

  override suspend fun connect(
    space: Space,
    documentPath: String,
    kernel: KernelChoice?,
    sessionType: SessionType?,
  ): KernelSession {
    connectCount++
    connectedPaths += documentPath
    connectedSessionTypes += sessionType
    return delegate.connect(space, documentPath, kernel, sessionType)
  }

  private val interrupted = CompletableDeferred<Unit>()

  val executedSource = mutableListOf<String>()

  /** Sessions the editor closed on its way out; empty means it never opened one. */
  val disconnected = mutableListOf<KernelSession>()

  /**
   * Sessions the editor ended outright. Recorded apart from [disconnected] because the two are
   * opposite claims about the kernel - one leaves it running, the other does not.
   */
  val shutDown = mutableListOf<KernelSession>()

  /** Sessions the editor replaced. Ordered against [executed], which is what a compound restart needs. */
  val restarted = mutableListOf<KernelSession>()

  override suspend fun execute(session: KernelSession, cellId: String, code: String): Flow<KernelEvent> {
    executed += cellId
    executedSource += code
    return flow {
      if (runsUntilInterrupted) interrupted.await()
      if (cellId == raiseOn) {
        emit(KernelEvent.Output(cellId, CellOutput.Error("ValueError", "boom", emptyList())))
      }
      emit(KernelEvent.Idle)
    }
  }

  override suspend fun interrupt(session: KernelSession) {
    interruptCount++
    // A refused interrupt releases nothing: the held run ends only through its own channel.
    interruptFailure?.let { throw it }
    interrupted.complete(Unit)
  }

  /** Lets every held run finish unanswered - how a detached run ends when its session is shut down elsewhere. */
  fun endHeldRuns() {
    interrupted.complete(Unit)
  }

  override suspend fun disconnect(session: KernelSession) {
    disconnected += session
  }

  override suspend fun shutdown(session: KernelSession) {
    shutDown += session
  }

  override suspend fun restart(session: KernelSession) {
    restarted += session
  }
}

/** A PATCH that holds until released, the way [SlowToConnectKernelGateway] gates a connect. */
internal class SlowToChangeKernelGateway : KernelGateway by FakeKernelGateway() {
  private val changeable = CompletableDeferred<Unit>()

  override suspend fun changeKernel(session: KernelSession, kernel: KernelChoice): KernelSession {
    changeable.await()
    return session.copy(kernelName = (kernel as? KernelChoice.Spec)?.name ?: session.kernelName)
  }

  fun letItChange() = changeable.complete(Unit)
}

/**
 * A gateway that refuses the first [refusals] `execute` asks handed back to it, the way
 * `BaseSpaceKernelGateway` refuses one issued by a server that has since been stopped.
 *
 * [serverWasReplaced] is the other half of that picture: every session minted so far goes stale at
 * once on *every* verb, the way `IssuedSessions` clears its whole id set when the server generation
 * moves - the distinction a stale `interrupt`/`restart`/`changeKernel` needs, since [refusals]
 * counts `execute` calls only.
 */
internal class StaleSessionKernelGateway(
  private val refusals: Int,
  private val fake: FakeKernelGateway = FakeKernelGateway(),
) : KernelGateway by fake {
  var connectCount = 0
    private set

  /** The [KernelChoice] each [connect] carried, in order - what a reconnect re-asked for. */
  val connectsAskedFor = mutableListOf<KernelChoice?>()

  /** Sessions whose [restart] reached the server - `SessionContext.restart`'s POST. */
  val restarted = mutableListOf<KernelSession>()
  var interruptCount = 0
    private set

  private var refused = 0
  private val mintedIds = mutableSetOf<String>()
  private val staleIds = mutableSetOf<String>()
  private var holdsRuns = false
  private val releasedRuns = CompletableDeferred<Unit>()

  /** Every session this gateway minted is stale from here on - the server under them is gone. */
  fun serverWasReplaced() {
    staleIds += mintedIds
  }

  /** Executions suspend until [releaseRuns] - a kernel still busy on what it was asked. */
  fun holdRuns() {
    holdsRuns = true
  }

  fun releaseRuns() {
    releasedRuns.complete(Unit)
  }

  private fun refuseIfStale(session: KernelSession) {
    if (session.id in staleIds) throw StaleKernelSessionException(session.id)
  }

  override suspend fun connect(
    space: Space,
    documentPath: String,
    kernel: KernelChoice?,
    sessionType: SessionType?,
  ): KernelSession {
    connectCount++
    connectsAskedFor += kernel
    return KernelSession(
      id = "session-$connectCount",
      spaceId = space.id,
      kernelId = "kernel-$connectCount",
      kernelName = (kernel as? KernelChoice.Spec)?.name ?: "python3",
      serverSessionId = "server-session-$connectCount",
    ).also { mintedIds += it.id }
  }

  override suspend fun execute(session: KernelSession, cellId: String, code: String): Flow<KernelEvent> {
    refuseIfStale(session)
    if (refused < refusals) {
      refused++
      throw StaleKernelSessionException(session.id)
    }
    return flow {
      if (holdsRuns) releasedRuns.await()
      emitAll(fake.execute(session, cellId, code))
    }
  }

  override suspend fun interrupt(session: KernelSession) {
    refuseIfStale(session)
    interruptCount++
  }

  override suspend fun restart(session: KernelSession) {
    refuseIfStale(session)
    restarted += session
  }

  override suspend fun changeKernel(session: KernelSession, kernel: KernelChoice): KernelSession {
    refuseIfStale(session)
    return fake.changeKernel(session, kernel)
  }
}

/** Remembers which document each session was opened for, which a rename changes. */
internal class RecordingConnectKernelGateway(private val fake: FakeKernelGateway = FakeKernelGateway()) :
  KernelGateway by fake {
  val paths = mutableListOf<String>()

  override suspend fun connect(
    space: Space,
    documentPath: String,
    kernel: KernelChoice?,
    sessionType: SessionType?,
  ): KernelSession {
    paths += documentPath
    return fake.connect(space, documentPath, kernel, sessionType)
  }
}

/**
 * ipykernel's order for `name = input("Name?"); print("hi", name)`: an `input_request`, then
 * nothing until the reply - or until an interrupt, which ends the cell instead.
 */
internal class AskingUntilAnsweredKernelGateway : KernelGateway by FakeKernelGateway() {
  val replies = mutableListOf<Pair<KernelInputRequest, String>>()
  private val answered = CompletableDeferred<String?>()

  override suspend fun execute(session: KernelSession, cellId: String, code: String): Flow<KernelEvent> = flow {
    emit(KernelEvent.InputRequested(cellId, ASKED))
    val answer = answered.await()
    if (answer != null) emit(KernelEvent.Output(cellId, CellOutput.Stream(StreamName.STDOUT, "hi $answer\n")))
    emit(KernelEvent.Idle)
  }

  override suspend fun replyInput(session: KernelSession, request: KernelInputRequest, value: String) {
    replies += request to value
    answered.complete(value)
  }

  override suspend fun interrupt(session: KernelSession) {
    answered.complete(null)
  }

  companion object {
    val ASKED = KernelInputRequest(prompt = "Name?", password = false, requestHeader = """{"msg_id":"r1"}""")
  }
}

/** Named fake for the failure path: connecting is fine, executing never works. */
internal class UnreachableKernelGateway : KernelGateway by FakeKernelGateway() {
  override suspend fun execute(session: KernelSession, cellId: String, code: String): Flow<KernelEvent> =
    flow { throw IllegalStateException("closed early: 1006") }
}
