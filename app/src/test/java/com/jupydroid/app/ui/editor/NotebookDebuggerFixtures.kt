@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.editor

import com.jupydroid.app.data.fake.FakeKernelDebugger
import com.jupydroid.app.data.fake.FakeKernelGateway
import com.jupydroid.app.domain.model.DebugStack
import com.jupydroid.app.domain.model.DebugVariableGroup
import com.jupydroid.app.domain.port.DebugEvent
import com.jupydroid.app.domain.port.DebugScope
import com.jupydroid.app.domain.port.DebugStackFrame
import com.jupydroid.app.domain.port.DebugVariable
import com.jupydroid.app.domain.port.KernelDebugger
import com.jupydroid.app.domain.port.KernelSession
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle

// The session and the two-frame stack the debugger suites stop on, and the one call that walks a
// stop from its line through the scopes to a variable's children.

/**
 * [RecordingKernelGateway] delegates `connect` to a fresh `FakeKernelGateway` per test, so the
 * session under test is always its first mint.
 */
internal val runningSession = FakeKernelGateway.mints(sessionNumber = 1)

internal val session = KernelSession(
  id = "s1",
  spaceId = "base",
  kernelId = "k1",
  kernelName = "python3",
  serverSessionId = "ss1",
)

/**
 * A two-frame stack, scripted for `NotebookDebuggerStopTest`'s chain walk and for
 * `NotebookDebuggerFramesTest`'s frame selection.
 */
internal val topFrame = DebugStackFrame(id = 5, name = "<module>", line = 3, column = 1)

internal val innerFrame = DebugStackFrame(id = 6, name = "helper", line = 10, column = 1)

internal val localsScope = DebugScope(name = "Locals", variablesReference = 201, expensive = false)

internal val localsVariables = listOf(DebugVariable(name = "x", value = "41", type = "int", variablesReference = 0))

internal fun twoFrameFake() = FakeKernelDebugger().apply {
  stackFramesToReturn = listOf(topFrame, innerFrame)
  scopesToReturn = listOf(localsScope)
  variablesByReference = mapOf(201 to localsVariables)
}

/** Stops [codeCell] on [session] against [twoFrameFake]'s own stack, for a frame to be selected. */
internal suspend fun TestScope.stoppedAtInnerFrame(
  fake: FakeKernelDebugger,
  debugger: KernelDebugger = fake,
): Pair<EditorViewModel, Job> {
  val viewModel = loadedEditor(EditorSetup(cells = listOf(codeCell), debugger = debugger))
  val watcher = launch { viewModel.debugger.watchForStop(session, codeCell) }
  advanceUntilIdle()
  fake.emit(session, DebugEvent.Stopped(threadId = 9))
  advanceUntilIdle()
  return viewModel to watcher
}

/** A leaf inside some compound variable's own `variablesReference` - `expand`'s own fixture. */
internal val childVariable = DebugVariable(name = "0", value = "1", type = "int", variablesReference = 0)

internal val expectedDebugStack =
  DebugStack(frames = listOf(topFrame, innerFrame), groups = listOf(DebugVariableGroup("Locals", localsVariables)))
