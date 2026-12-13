package com.jupydroid.app.data.space

import com.jupydroid.app.domain.model.Space
import com.jupydroid.app.domain.port.KernelChoice
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A session's own lifetime over the real gateway: opened by a REST start, carried so it
 * can be shut down, moved onto another kernel by a PATCH, interrupted over REST, and
 * closed with the socket it owns.
 *
 * Split out of `RealKernelGatewayTest` once that file crossed the 500-line gate; the
 * gateway contract stays on `RealKernelGatewayTest`, so it runs once.
 */
class RealKernelGatewaySessionTest {
  @Test
  fun disconnect_closesTheSessionSocket() = runTest {
    val opener = ScriptedKernelSocketOpener(reply = { KernelFrames.successfulExecution(it) })
    val gateway = RealKernelGateway(KernelSockets(opener, FakeKernelLifecycle()))
    val session = gateway.connect(SPACE, "Analysis.ipynb")
    gateway.execute(session, "cell-1", "2 + 2").toList()

    gateway.disconnect(session)

    assertTrue("disconnect must close the socket", opener.closed)
  }

  /**
   * A shutdown is a disconnect **and** a `DELETE`, in that order.
   *
   * Both halves are asserted because either alone is a defect with a long fuse: the socket left
   * open outlives the kernel it points at, and the session left behind is the ~55 MiB the command
   * exists to reclaim.
   */
  @Test
  fun shutdown_closesTheSocketAndDeletesTheServersSession() = runTest {
    val opener = ScriptedKernelSocketOpener(reply = { KernelFrames.successfulExecution(it) })
    val lifecycle = FakeKernelLifecycle()
    val gateway = RealKernelGateway(KernelSockets(opener, lifecycle))
    val session = gateway.connect(SPACE, "Analysis.ipynb")
    gateway.execute(session, "cell-1", "2 + 2").toList()

    gateway.shutdown(session)

    assertTrue("shutdown must close the socket", opener.closed)
    assertEquals(listOf(session.serverSessionId), lifecycle.shutDownSessions)
  }

  /**
   * A picked kernel is `kernel.name` on the session POST (`handlers.py:67-80`), and the started
   * model's `kernel.name` is what the session then carries - the picker row and the file's
   * `metadata.kernelspec` are both written from it.
   */
  @Test
  fun connect_startsTheSessionWithTheChosenKernel() = runTest {
    val lifecycle = FakeKernelLifecycle()
    val gateway = RealKernelGateway(KernelSockets(ScriptedKernelSocketOpener(reply = { emptyList() }), lifecycle))

    val session = gateway.connect(SPACE, "Analysis.ipynb", KernelChoice.Spec("julia"))

    assertEquals(listOf(KernelChoice.Spec("julia")), lifecycle.startedWith)
    assertEquals("julia", session.kernelName)
  }

  /**
   * A kernel change binds a **different kernel id** (`handlers.py:patch` starts the named one and
   * shuts the old down), while the session - and so the socket map's key - stays. The socket
   * bound to the old kernel is stale, so it is closed and the next use opens one for the new id.
   */
  @Test
  fun changeKernel_reopensTheSocketForTheNewKernel() = runTest {
    val opener = ScriptedKernelSocketOpener(reply = { KernelFrames.successfulExecution(it) })
    val gateway = RealKernelGateway(KernelSockets(opener, FakeKernelLifecycle()))
    val session = gateway.connect(SPACE, "Analysis.ipynb")
    gateway.execute(session, "cell-1", "2 + 2").toList()

    val changed = gateway.changeKernel(session, KernelChoice.Spec("julia"))
    gateway.execute(changed, "cell-2", "3 + 3").toList()

    assertEquals(2, opener.openCount)
    assertEquals(changed.kernelId, opener.openedKernelId)
    assertTrue("the old kernel's socket must be closed", opener.closed)
  }

  /** The change addresses the session's own id - `PATCH api/sessions/<serverSessionId>`. */
  @Test
  fun changeKernel_patchesTheServersOwnSessionId() = runTest {
    val lifecycle = FakeKernelLifecycle(serverSessionId = "server-session-9")
    val gateway = RealKernelGateway(KernelSockets(ScriptedKernelSocketOpener(reply = { emptyList() }), lifecycle))
    val session = gateway.connect(SPACE, "Analysis.ipynb")

    gateway.changeKernel(session, KernelChoice.Spec("julia"))

    assertEquals(listOf("server-session-9" to KernelChoice.Spec("julia")), lifecycle.kernelChanges)
  }

  /** The session id the server filed, never our own - they address different things. */
  @Test
  fun connect_carriesTheServersSessionIdSoItCanBeShutDown() = runTest {
    val lifecycle = FakeKernelLifecycle(serverSessionId = "server-session-9")
    val gateway = RealKernelGateway(KernelSockets(ScriptedKernelSocketOpener(reply = { emptyList() }), lifecycle))

    val session = gateway.connect(SPACE, "Analysis.ipynb")

    assertEquals("server-session-9", session.serverSessionId)
  }

  @Test
  fun connect_startsARealKernelAndBindsTheSessionToIt() = runTest {
    val lifecycle = FakeKernelLifecycle(kernelId = "kernel-from-server")
    val gateway = RealKernelGateway(KernelSockets(ScriptedKernelSocketOpener(reply = { emptyList() }), lifecycle))

    val session = gateway.connect(SPACE, "Analysis.ipynb")

    assertEquals("kernel-from-server", session.kernelId)
    assertEquals(1, lifecycle.startCount)
  }

  /** Interrupt goes over REST, because a busy kernel is not reading its shell channel. */
  @Test
  fun interrupt_asksTheServerToInterruptTheSessionsKernel() = runTest {
    val lifecycle = FakeKernelLifecycle(kernelId = "kernel-9")
    val gateway = RealKernelGateway(KernelSockets(ScriptedKernelSocketOpener(reply = { emptyList() }), lifecycle))
    val session = gateway.connect(SPACE, "Analysis.ipynb")

    gateway.interrupt(session)

    assertEquals(listOf("kernel-9"), lifecycle.interrupted)
  }

  /** A kernel that will not start must surface, not leave a session pointing at nothing. */
  @Test
  fun connect_failsWhenTheServerWillNotStartAKernel() = runTest {
    val gateway =
      RealKernelGateway(
        KernelSockets(
          ScriptedKernelSocketOpener(reply = {
            emptyList()
          }),
          FakeKernelLifecycle(failWith = KernelLifecycleException("HTTP 500")),
        ),
      )

    val failure = runCatching { gateway.connect(SPACE, "Analysis.ipynb") }

    assertTrue("expected connect to fail, got $failure", failure.isFailure)
  }

  private companion object {
    val SPACE = Space(id = "base", name = "Base", kernels = emptyList())
  }
}
