package com.jupydroid.app.data.space

import com.jupydroid.app.data.fake.FakeKernelDebugger
import com.jupydroid.app.data.fake.FakeKernelGateway
import com.jupydroid.app.domain.model.Space
import com.jupydroid.app.domain.port.KernelSession
import com.jupydroid.app.domain.port.ServerConnection
import com.jupydroid.app.domain.port.ServerLauncher
import com.jupydroid.app.domain.port.StaleKernelSessionException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import kotlin.concurrent.thread

/**
 * Mirrors [BaseSpaceKernelGatewayTest]'s stale-session coverage: the debugger has no `connect()`
 * of its own to issue a session, so [attach][com.jupydroid.app.domain.port.KernelDebugger.attach]
 * is the call that "issues" one here, the same way `connect` does for the gateway.
 */
class BaseSpaceKernelDebuggerTest {
  @Test
  fun configurationDone_refusesASessionNeverAttachedToTheLiveServer() = runTest {
    val debugger = debugger(RecordingServerLauncher())

    val failure = runCatching { debugger.configurationDone(SESSION) }

    assertTrue(
      "expected an unattached session to be refused, got ${failure.exceptionOrNull()}",
      failure.exceptionOrNull() is StaleKernelSessionException,
    )
  }

  @Test
  fun configurationDone_worksOnceTheSessionHasAttached() = runTest {
    val debugger = debugger(RecordingServerLauncher())
    debugger.attach(SESSION)

    debugger.configurationDone(SESSION) // must not throw
  }

  /** The debugger's own version: a session attached before a server restart is stale after it. */
  @Test
  fun attach_issuesASessionTheServerItStartedKnows() = runTest {
    val debugger = debugger(RecordingServerLauncher(diesAfterFirstStart = true))
    debugger.attach(STRANDED_SESSION) // stranded when the first server dies

    debugger.attach(SESSION)

    debugger.configurationDone(SESSION) // does not throw
    val failure = runCatching { debugger.configurationDone(STRANDED_SESSION) }
    assertTrue(
      "expected the stranded session to be refused, got ${failure.exceptionOrNull()}",
      failure.exceptionOrNull() is StaleKernelSessionException,
    )
  }

  /**
   * The reason this class shares [PerRunningServer]&lt;[KernelSockets]&gt; with
   * [BaseSpaceKernelGateway] rather than building its own: a `debug_request` reuses the identical
   * per-session socket `execute`/`complete`/`history` already share, not a second one.
   */
  @Test
  fun attach_survivesTheGatewayHavingAlreadyBuiltTheSharedSockets() = runTest {
    val launcher = RecordingServerLauncher()
    val space = clientTestSpaceServer(launcher)
    val sockets = fakeSockets(space)
    val gateway = BaseSpaceKernelGateway(sockets, { FakeKernelGateway() })
    val debugger = BaseSpaceKernelDebugger(sockets, { FakeKernelDebugger() })

    gateway.connect(SPACE, "Analysis.ipynb")
    debugger.attach(SESSION)

    assertEquals(1, launcher.startCount)
  }

  /**
   * `attach` runs on the run's own `kernelScope` and the screen's calls run beside it, so two
   * attaches reach the set and the sockets at once. Clearing the set and swapping the sockets is
   * one step, and a session attached while another thread resets them is one the next `step` is
   * refused for.
   */
  @Test
  fun concurrentAttachesStayAttached() {
    val debugger = debugger(RecordingServerLauncher())
    val start = CountDownLatch(1)
    val workers = (0 until THREAD_COUNT).map { threadIndex -> thread { attachMany(debugger, threadIndex, start) } }
    start.countDown()
    workers.forEach(Thread::join)

    // Every attach must survive the set's concurrent writes; a lost one is refused here.
    repeat(THREAD_COUNT * PER_THREAD) { index -> runBlocking { debugger.configurationDone(session(index)) } }
  }

  private fun attachMany(debugger: BaseSpaceKernelDebugger, threadIndex: Int, start: CountDownLatch) = runBlocking {
    start.await()
    repeat(PER_THREAD) { index -> debugger.attach(session(threadIndex * PER_THREAD + index)) }
  }

  private fun session(index: Int) = SESSION.copy(id = "session-$index", serverSessionId = "s-$index")

  private fun debugger(launcher: RecordingServerLauncher): BaseSpaceKernelDebugger {
    val server = clientTestSpaceServer(launcher)
    return BaseSpaceKernelDebugger(
      sharedSockets = fakeSockets(server),
      debuggerFor = { FakeKernelDebugger() },
    )
  }

  /** `debuggerFor` above never reads it - a placeholder is enough wherever `FakeKernelDebugger` stands in. */
  private fun fakeSockets(server: SpaceServer): PerRunningServer<KernelSockets> = PerRunningServer(server) {
    KernelSockets(ScriptedKernelSocketOpener(reply = { emptyList() }), FakeKernelLifecycle())
  }

  private inner class RecordingServerLauncher(
    /** Simulates the first server process dying; the one started after it survives. */
    private val diesAfterFirstStart: Boolean = false,
  ) : ServerLauncher {
    var startCount = 0
      private set

    override suspend fun start(space: Space): ServerConnection {
      startCount++
      return ServerConnection(baseUrl = "http://127.0.0.1:8888/", port = 8888, token = "t")
    }

    override suspend fun stop() = Unit

    override fun isRunning(): Boolean = startCount > when (diesAfterFirstStart) {
      true -> 1
      false -> 0
    }

    override suspend fun awaitExit() = Unit
  }

  private companion object {
    const val THREAD_COUNT = 8
    const val PER_THREAD = 100

    val SPACE = Space(id = "base", name = "Base", kernels = emptyList())
    val SESSION = KernelSession(
      id = "session-1",
      spaceId = "base",
      kernelId = "kernel-1",
      kernelName = "python3",
      serverSessionId = "s-1",
    )
    val STRANDED_SESSION =
      KernelSession(
        id = "session-0",
        spaceId = "base",
        kernelId = "kernel-0",
        kernelName = "python3",
        serverSessionId = "s-0",
      )
  }
}
