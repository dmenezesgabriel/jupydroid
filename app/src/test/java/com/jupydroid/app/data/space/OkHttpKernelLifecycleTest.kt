package com.jupydroid.app.data.space

import com.jupydroid.app.domain.port.SessionType
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Driven against a real loopback server, for the same reason the socket opener is. */
class OkHttpKernelLifecycleTest : OkHttpKernelFixture() {
  /**
   * A kernel is started by creating a **session**, which is the only way JupyterLab starts one.
   *
   * `startSession()` POSTs `api/sessions` (`packages/services/src/session/restapi.ts`) and the
   * document's `Context` is what supplies the model: `SessionContext({path, type, name, ...})`
   * (`packages/docregistry/src/context.ts:82-90`). The kernel comes back *inside* that model -
   * `{id, name, path, type, kernel: {id, name} | null}` (`session/session.ts:381-390`) - so the
   * kernel id is read from `kernel.id` rather than from the top level, which is `POST /api/kernels`'
   * shape and no longer what is being asked.
   */
  @Test
  fun start_createsASessionAndReturnsItsKernelsId() = runTest {
    serverRule.server.enqueue(
      MockResponse(
        code = 201,
        body = """{"id":"session-1","path":"Analysis.ipynb","kernel":{"id":"kernel-abc","name":"python3"}}""",
      ),
    )

    val started = lifecycle().start("Analysis.ipynb")

    assertEquals("kernel-abc", started.kernelId)
    // The session's own id, not the kernel's: `DELETE api/sessions/<id>` addresses this one, and
    // reading `kernel.id` for it would delete a session that does not exist.
    assertEquals("session-1", started.serverSessionId)
    val request = takeRequest()
    assertEquals("POST", request.method)
    assertEquals("/api/sessions", request.target)
    assertEquals("token secret-token", request.headers["Authorization"])
  }

  /**
   * Reopening a document reattaches to the kernel it already has, and the **server** is what
   * decides that - `SessionRootHandler.post` looks the path up before it creates anything:
   *
   *     exists = await ensure_async(sm.session_exists(path=path))
   *     if exists:  s_model = await sm.get_session(path=path)
   *     else:       s_model = await sm.create_session(path=path, ...)
   *
   * (`services/sessions/handlers.py`, read out of the server in our own rootfs), which is why
   * `startSession`'s own docstring says it will "return an existing session if the session path
   * already exists". So this needs no lookup of ours: it needs the kernel id to come from the
   * response instead of being assumed new, and that is what is asserted here.
   */
  @Test
  fun start_reattachesToTheKernelTheServerAlreadyHasForThatPath() = runTest {
    // `kernel.name` is always present beside `id` in a kernel model - `kernelspec_name` is
    // stored on the kernel and echoed back (`services/kernels/kernelmanager.py:kernel_model`).
    val session = """{"id":"session-1","path":"Analysis.ipynb","kernel":{"id":"kernel-abc","name":"python3"}}"""
    serverRule.server.enqueue(MockResponse(code = 201, body = session))
    serverRule.server.enqueue(MockResponse(code = 201, body = session))
    val lifecycle = lifecycle()

    val first = lifecycle.start("Analysis.ipynb")
    val second = lifecycle.start("Analysis.ipynb")

    assertEquals(first, second)
    assertEquals("kernel-abc", second.kernelId)
  }

  /**
   * `type` is the document's kind, and the rule is the reference's own one-liner:
   * `type: ext === '.ipynb' ? 'notebook' : 'file'` (`packages/docregistry/src/context.ts:86`).
   */
  @Test
  fun start_callsANotebookANotebookAndAnythingElseAFile() = runTest {
    serverRule.server.enqueue(MockResponse(code = 201, body = KERNEL_SESSION))
    serverRule.server.enqueue(MockResponse(code = 201, body = KERNEL_SESSION))
    val lifecycle = lifecycle()

    lifecycle.start("Analysis.ipynb")
    lifecycle.start("scratch.py")

    assertEquals("""{"path":"Analysis.ipynb","type":"notebook","name":"Analysis.ipynb"}""", takeRequest().body?.utf8())
    assertEquals("""{"path":"scratch.py","type":"file","name":"scratch.py"}""", takeRequest().body?.utf8())
  }

  /**
   * `type` is the opener's to declare, not only the path's to imply: `ConsolePanel` opens its
   * `SessionContext` with `type: 'console'` (`packages/console/src/panel.ts:71`) over a
   * `console-<count>-<uuid>` path the `.ipynb` rule above would call a `file` - and
   * `running:kernel-open-session` reads the server's copy of this field to pick `console:open`
   * over `docmanager:open`, so a console declared `file` can never be reached as one.
   */
  @Test
  fun start_postsTheSessionTypeTheCallerDeclared() = runTest {
    serverRule.server.enqueue(MockResponse(code = 201, body = KERNEL_SESSION))

    lifecycle().start("reports/console-1-abc", sessionType = SessionType.CONSOLE)

    assertEquals(
      """{"path":"reports/console-1-abc","type":"console","name":"console-1-abc"}""",
      takeRequest().body?.utf8(),
    )
  }

  /** With no `kernel` in the body the server picks its default; we still have to send valid JSON. */
  @Test
  fun start_sendsAJsonBodySoTheServerAcceptsThePost() = runTest {
    serverRule.server.enqueue(MockResponse(code = 201, body = KERNEL_SESSION))

    lifecycle().start("Analysis.ipynb")

    val request = takeRequest()
    assertTrue(
      "expected a JSON content type, was '${request.headers["Content-Type"]}'",
      request.headers["Content-Type"]!!.startsWith("application/json"),
    )
  }

  /**
   * The kernel is started **at the notebook's path**, which is what gives it a working directory.
   *
   * `jupyter_server` only sets one when it is given a path:
   *
   *     if path is not None:
   *         kwargs["cwd"] = self.cwd_for_path(path, env=kwargs.get("env", {}))
   *
   * (`services/kernels/kernelmanager.py:_async_start_kernel`, read out of the server in our own
   * rootfs). With no path there is no `cwd` at all and the kernel inherits the server process's -
   * which on the device is a **read-only filesystem**, so `open('data.csv', 'w')` in a cell raised
   * `OSError: [Errno 30] Read-only file system`. The promise that a notebook can `open()` a file
   * the user can see had never actually held for a relative path.
   *
   * The session is where JupyterLab puts that path - `SessionContext({path: this._path, type:
   * 'notebook', ...})` (`packages/docregistry/src/context.ts:82-90`) - and `create_session` hands
   * it to the same `start_kernel(path=...)`.
   */
  @Test
  fun start_asksForTheKernelAtTheNotebooksPathSoItHasAWorkingDirectory() = runTest {
    serverRule.server.enqueue(MockResponse(code = 201, body = KERNEL_SESSION))

    lifecycle().start("reports/Analysis.ipynb")

    assertEquals(
      """{"path":"reports/Analysis.ipynb","type":"notebook","name":"Analysis.ipynb"}""",
      takeRequest().body?.utf8(),
    )
  }

  /**
   * The server turns the *document* path into the directory holding it, so this sends the path.
   *
   * `name` is the basename beside it, which is `PathExt.basename(localPath)` in the reference and
   * is what the server's session list shows a document as.
   */
  @Test
  fun start_sendsTheDocumentPathRatherThanItsDirectory() = runTest {
    serverRule.server.enqueue(MockResponse(code = 201, body = KERNEL_SESSION))

    lifecycle().start("Analysis.ipynb")

    assertEquals("""{"path":"Analysis.ipynb","type":"notebook","name":"Analysis.ipynb"}""", takeRequest().body?.utf8())
  }

  @Test
  fun start_failsLoudlyWhenTheServerWillNotStartAKernel() = runTest {
    serverRule.server.enqueue(MockResponse(code = 500, body = "boom"))

    val failure = runCatching { lifecycle().start("Analysis.ipynb") }

    assertTrue("expected a failure, got $failure", failure.isFailure)
    assertTrue(
      "the message must carry the status, was '${failure.exceptionOrNull()?.message}'",
      failure.exceptionOrNull()?.message?.contains("500") == true,
    )
  }

  /**
   * A session with no kernel is not a kernel; returning "" would fail later and further away.
   *
   * `kernel` is nullable in the model (`session/session.ts:389`), so this is a shape the server is
   * entitled to send, not a malformed response.
   */
  @Test
  fun start_failsWhenTheSessionCarriesNoKernel() = runTest {
    serverRule.server.enqueue(MockResponse(code = 201, body = """{"id":"session-1","kernel":null}"""))

    val failure = runCatching { lifecycle().start("Analysis.ipynb") }

    assertTrue("expected a failure, got $failure", failure.isFailure)
  }

  /**
   * A session with no id of its own cannot be shut down later, and an empty string would send
   * `DELETE api/sessions/` - a different endpoint answering about something else. Failing at the
   * response is failing where the malformed thing is.
   */
  @Test
  fun start_failsWhenTheSessionCarriesNoIdOfItsOwn() = runTest {
    serverRule.server.enqueue(MockResponse(code = 201, body = """{"kernel":{"id":"kernel-abc"}}"""))

    val failure = runCatching { lifecycle().start("Analysis.ipynb") }

    assertTrue("expected a failure, got $failure", failure.isFailure)
  }
}
