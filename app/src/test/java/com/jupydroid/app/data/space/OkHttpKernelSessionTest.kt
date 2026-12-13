package com.jupydroid.app.data.space

import com.jupydroid.app.domain.port.KernelSessionModel
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What a session offers once it is running: the two kernel actions the server takes over
 * REST - an interrupt, a restart - the delete that ends it, and the list a panel reads.
 * Against a real loopback server for the reason `OkHttpKernelLifecycleTest` is.
 *
 * Split out of `OkHttpKernelLifecycleTest` once that file crossed the 500-line gate.
 */
class OkHttpKernelSessionTest : OkHttpKernelFixture() {
  @Test
  fun interrupt_postsToTheKernelsInterruptEndpoint() = runTest {
    serverRule.server.enqueue(MockResponse(code = 204))

    lifecycle().interrupt("kernel-abc")

    val request = takeRequest()
    assertEquals("POST", request.method)
    assertEquals("/api/kernels/kernel-abc/interrupt", request.target)
  }

  @Test
  fun interrupt_failsLoudlyWhenTheKernelIsGone() = runTest {
    serverRule.server.enqueue(MockResponse(code = 404, body = "no such kernel"))

    val failure = runCatching { lifecycle().interrupt("kernel-gone") }

    assertTrue("expected a failure, got $failure", failure.isFailure)
  }

  /**
   * `POST /api/kernels/<id>/restart`, the same shape as interrupt and the endpoint JupyterLab
   * calls (`packages/services/src/kernel/restapi.ts:127-145`).
   */
  @Test
  fun restart_postsToTheKernelsRestartEndpoint() = runTest {
    serverRule.server.enqueue(MockResponse(code = 200, body = "{\"id\":\"kernel-abc\",\"name\":\"python3\"}"))

    lifecycle().restart("kernel-abc")

    val request = takeRequest()
    assertEquals("POST", request.method)
    assertEquals("/api/kernels/kernel-abc/restart", request.target)
  }

  @Test
  fun restart_failsLoudlyWhenTheKernelIsGone() = runTest {
    serverRule.server.enqueue(MockResponse(code = 404, body = "no such kernel"))

    val failure = runCatching { lifecycle().restart("kernel-gone") }

    assertTrue("expected a failure, got $failure", failure.isFailure)
  }

  /**
   * `DELETE api/sessions/<id>`, addressed by the **session** id and not the kernel's.
   *
   * The endpoint is the reference's `shutdownSession`
   * (`packages/services/src/session/restapi.ts:59-63`), and the server in our own rootfs answers
   * it at `SessionHandler.delete` -> `sm.delete_session(session_id)`, which shuts the kernel down
   * as part of removing the session (`services/sessions/handlers.py:203-212`).
   */
  @Test
  fun shutdownSession_deletesTheSessionOnTheServer() = runTest {
    serverRule.server.enqueue(MockResponse(code = 204))

    lifecycle().shutdownSession("session-1")

    val request = takeRequest()
    assertEquals("DELETE", request.method)
    assertEquals("/api/sessions/session-1", request.target)
    assertEquals("token secret-token", request.headers["Authorization"])
  }

  /**
   * 404 is **not** a failure: the session is gone, which is what the caller asked for.
   *
   * The reference `console.warn`s and returns (`restapi.ts:65-70`), and the reason it can happen
   * here is ours as well as theirs - `jupyter_server` culls an idle kernel on its own, so a
   * notebook left open across the cull would ask to shut down a session the server has already
   * forgotten.
   */
  @Test
  fun shutdownSession_treatsAnAlreadyGoneSessionAsDone() = runTest {
    serverRule.server.enqueue(MockResponse(code = 404, body = """{"message":"Session not found"}"""))

    lifecycle().shutdownSession("session-gone")
  }

  /**
   * 410 is the one status that is worse than a plain error, so it keeps the server's own sentence:
   * "the kernel was deleted but the session was not" (`restapi.ts:71-76`), which
   * `SessionHandler.delete` raises as `HTTPError(410, "Kernel deleted before session")`.
   */
  @Test
  fun shutdownSession_failsWhenTheKernelWentButTheSessionStayed() = runTest {
    serverRule.server.enqueue(MockResponse(code = 410, body = "Kernel deleted before session"))

    val failure = runCatching { lifecycle().shutdownSession("session-1") }

    val message = failure.exceptionOrNull()?.message.orEmpty()
    assertTrue("expected a failure, got $failure", failure.isFailure)
    assertTrue("the message must name the session, was '$message'", message.contains("session-1"))
    assertTrue("the message must carry the status, was '$message'", message.contains("410"))
  }

  /**
   * Anything that is not 404, 410 or 204 is an error - including a 200. The reference is explicit
   * about the last one: `else if (response.status !== 204) { throw }` (`restapi.ts:77-80`), so a
   * server answering 200 has not done what was asked and must not be read as success.
   */
  @Test
  fun shutdownSession_refusesAnyStatusThatIsNotTheOneTheApiPromises() = runTest {
    serverRule.server.enqueue(MockResponse(code = 200, body = "{}"))

    val failure = runCatching { lifecycle().shutdownSession("session-1") }

    assertTrue("200 is not 204 and must not pass, got $failure", failure.isFailure)
  }

  /**
   * `GET api/sessions` - `listSessions` (`packages/services/src/session/restapi.ts:86-89`), the
   * call the running extension's session manager wraps in its `Poll`.
   *
   * Each model is `{id, name, path, type, kernel}` (`session/session.ts:381-390`): the panel
   * needs the id to shut the session down, the path to open its document, and the kernel's
   * id and name to say what it is.
   */
  @Test
  fun sessions_listsWhatTheServerIsHolding() = runTest {
    serverRule.server.enqueue(MockResponse(code = 200, body = "[$KERNEL_SESSION_JSON]"))

    val sessions = lifecycle().sessions()

    assertEquals(
      listOf(KernelSessionModel("session-1", "k1", "python3", "reports/Analysis.ipynb", "Analysis.ipynb", "notebook")),
      sessions,
    )
    val request = takeRequest()
    assertEquals("GET", request.method)
    assertEquals("/api/sessions", request.target)
    assertEquals("token secret-token", request.headers["Authorization"])
  }

  /** A server holding no sessions answers `[]`, which the panel draws as an empty section. */
  @Test
  fun sessions_answersAnEmptyListWhenNothingRuns() = runTest {
    serverRule.server.enqueue(MockResponse(code = 200, body = "[]"))

    assertEquals(emptyList<KernelSessionModel>(), lifecycle().sessions())
  }

  /**
   * `kernel` is nullable in the model (`session/session.ts:389`) - the server is entitled to
   * report a session whose kernel is already gone, and dropping the row would hide something
   * the running panel exists to show. The kernel fields come back null rather than failing the
   * whole list, which is the difference between this and [start_failsWhenTheSessionCarriesNoKernel]:
   * a session being *started* without a kernel is a failure, a session being *listed* without
   * one is information.
   */
  @Test
  fun sessions_keepsAKernelLessSessionVisible() = runTest {
    val kernelLess = """[{"id":"session-2","name":"scratch.py","path":"scratch.py","type":"file","kernel":null}]"""
    serverRule.server.enqueue(MockResponse(code = 200, body = kernelLess))

    val sessions = lifecycle().sessions()

    assertEquals(null, sessions.single().kernelId)
    assertEquals(null, sessions.single().kernelName)
    assertEquals("session-2", sessions.single().serverSessionId)
  }

  /** A row with no id cannot be shut down later - failing at the response, as `start` does. */
  @Test
  fun sessions_failsWhenARowCarriesNoId() = runTest {
    val idLess = """[{"name":"Analysis.ipynb","path":"Analysis.ipynb","type":"notebook","kernel":{"id":"k1"}}]"""
    serverRule.server.enqueue(MockResponse(code = 200, body = idLess))

    val failure = runCatching { lifecycle().sessions() }

    assertTrue("expected a failure, got $failure", failure.isFailure)
  }

  /** The status and body belong in the message, the same rule `POST` failures already keep. */
  @Test
  fun sessions_failsLoudlyWhenTheServerRefusesTheList() = runTest {
    serverRule.server.enqueue(MockResponse(code = 500, body = "boom"))

    val failure = runCatching { lifecycle().sessions() }

    assertTrue("expected a failure, got $failure", failure.isFailure)
    assertTrue(
      "the message must carry the status, was '${failure.exceptionOrNull()?.message}'",
      failure.exceptionOrNull()?.message?.contains("500") == true,
    )
  }
}
