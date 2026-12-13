@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.editor

import com.jupydroid.app.data.fake.FakeKernelDebugger
import com.jupydroid.app.domain.port.BreakpointRequest
import com.jupydroid.app.domain.port.DebugEvent
import com.jupydroid.app.domain.port.DebugScope
import com.jupydroid.app.domain.port.DebugStackFrame
import com.jupydroid.app.domain.port.DebugVariable
import com.jupydroid.app.domain.port.KernelDebugger
import com.jupydroid.app.domain.port.KernelGateway
import com.jupydroid.app.domain.port.KernelSession
import com.jupydroid.app.domain.port.StaleKernelSessionException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

// The kernel debuggers the debugger suites script: one whose attach can be held, one that records
// every call it forwards, and one that refuses an event for a session it never attached.

/**
 * Blocks [attach] until let go, so a test can prove a cell's debug session is armed **before**
 * it executes - the reason [NotebookCellRuns.eventsFor] calls [NotebookDebugger.startSession]
 * inside the same block that resolves the session [KernelGateway.execute] itself uses.
 */
internal class BlockingAttachKernelDebugger(private val fake: FakeKernelDebugger = FakeKernelDebugger()) :
  KernelDebugger by fake {
  private val attachable = CompletableDeferred<Unit>()

  override suspend fun attach(session: KernelSession) {
    attachable.await()
    fake.attach(session)
  }

  fun letAttachProceed() = attachable.complete(Unit)
}

/**
 * Records the order [NotebookDebugger.startSession] sends its four port calls in - what
 * [FakeKernelDebugger]'s own per-method recorders can't prove, since each is its own list.
 */
internal class RecordingKernelDebugger(private val fake: FakeKernelDebugger = FakeKernelDebugger()) :
  KernelDebugger by fake {
  val calls = mutableListOf<String>()

  override suspend fun attach(session: KernelSession) {
    calls += "attach"
    fake.attach(session)
  }

  override suspend fun dumpCell(session: KernelSession, code: String): String {
    calls += "dumpCell"
    return fake.dumpCell(session, code)
  }

  override suspend fun setBreakpoints(session: KernelSession, codeId: String, breakpoints: List<BreakpointRequest>) =
    fake.setBreakpoints(session, codeId, breakpoints).also { calls += "setBreakpoints" }

  override suspend fun configurationDone(session: KernelSession) {
    calls += "configurationDone"
    fake.configurationDone(session)
  }

  /** Which frame id each `scopes` call named, in order - the gate for "the top frame only". */
  val scopesRequestedForFrame = mutableListOf<Int>()

  /** Which `variablesReference` each `variables` call named, in order. */
  val variablesRequestedForReference = mutableListOf<Int>()

  override suspend fun stackTrace(session: KernelSession, threadId: Int): List<DebugStackFrame> {
    calls += "stackTrace"
    return fake.stackTrace(session, threadId)
  }

  override suspend fun scopes(session: KernelSession, frameId: Int): List<DebugScope> {
    calls += "scopes"
    scopesRequestedForFrame += frameId
    return fake.scopes(session, frameId)
  }

  override suspend fun variables(session: KernelSession, variablesReference: Int): List<DebugVariable> {
    calls += "variables"
    variablesRequestedForReference += variablesReference
    return fake.variables(session, variablesReference)
  }
}

/**
 * Mirrors `BaseSpaceKernelDebugger.known`'s real contract - `events` throws for a session that
 * was never `attach`ed - which [FakeKernelDebugger] alone does not, since its `events` answers
 * any session. Found this way, not guessed: a tablet Maestro run crashed the
 * app on an ordinary cell with no breakpoint, because [NotebookCellRuns] used to launch
 * [NotebookDebugger.watchForStop] for *every* run regardless of whether [NotebookDebugger.startSession]
 * ever attached.
 */
internal class ThrowsIfUnattachedKernelDebugger(private val fake: FakeKernelDebugger = FakeKernelDebugger()) :
  KernelDebugger by fake {
  private val attachedSessions = mutableSetOf<String>()

  override suspend fun attach(session: KernelSession) {
    attachedSessions += session.id
    fake.attach(session)
  }

  override fun events(session: KernelSession): Flow<DebugEvent> = when (session.id in attachedSessions) {
    true -> fake.events(session)
    false -> flow { throw StaleKernelSessionException(session.id) }
  }
}
