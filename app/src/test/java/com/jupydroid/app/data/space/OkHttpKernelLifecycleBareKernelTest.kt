package com.jupydroid.app.data.space

import com.jupydroid.app.domain.port.ServerConnection
import kotlinx.coroutines.test.runTest
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import mockwebserver3.junit4.MockWebServerRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.concurrent.TimeUnit

/**
 * Ending a kernel no session owns - `DELETE api/kernels/<id>`, which is how a pre-started spare the
 * first session could not bind is retired (ADR-0214). Against a real loopback server for the reason
 * [OkHttpKernelLifecycleTest] is.
 *
 * Apart from that test because the cases are their own subject and the shared file is at its
 * 500-line limit; the setup it needs is the same three fields.
 */
class OkHttpKernelLifecycleBareKernelTest {
  @get:Rule val serverRule = MockWebServerRule()

  /**
   * `DELETE api/kernels/<id>` - `shutdownKernel` (`jupyterlab@7f0e6906
   * packages/services/src/kernel/restapi.ts:112-118`) against `KernelHandler.delete`, which shuts
   * the kernel down and answers 204 (`jupyter_server 2.21.1 services/kernels/handlers.py` in the
   * shipped rootfs).
   */
  @Test
  fun shutdownBareKernel_deletesTheKernelById() = runTest {
    val server = serverRule.server
    server.enqueue(MockResponse(code = 204))
    val subject = lifecycle(server)

    subject.shutdownBareKernel("kernel-spare")

    val request = server.takeRequest(TIMEOUT_SECONDS, TimeUnit.SECONDS)!!
    assertEquals("DELETE", request.method)
    assertEquals("/api/kernels/kernel-spare", request.target)
    assertEquals("token secret-token", request.headers["Authorization"])
  }

  /** A kernel the server's own cull took first is gone, which is what the caller asked for. */
  @Test
  fun shutdownBareKernel_treatsAnAlreadyGoneKernelAsDone() = runTest {
    val server = serverRule.server
    server.enqueue(MockResponse(code = 404, body = """{"message":"Kernel does not exist"}"""))
    val subject = lifecycle(server)

    subject.shutdownBareKernel("kernel-gone")
  }

  /**
   * Only 204 and 404 mean the kernel is gone. A 200 has not done what was asked, and must not be
   * read as done - the spare would stay listed with nothing left to end it.
   */
  @Test
  fun shutdownBareKernel_refusesAnyStatusThatIsNotTheOneTheApiPromises() = runTest {
    val server = serverRule.server
    server.enqueue(MockResponse(code = 200, body = "{}"))
    val subject = lifecycle(server)

    val failure = runCatching { subject.shutdownBareKernel("kernel-spare") }

    val message = failure.toString()
    assertTrue("expected a failure, got $failure", failure.isFailure)
    assertTrue("the message must name the kernel, was '$message'", message.contains("kernel-spare"))
    assertTrue("the message must carry the status, was '$message'", message.contains("200"))
  }

  private fun lifecycle(server: MockWebServer): OkHttpKernelLifecycle {
    val url = server.url("/")
    val connection = ServerConnection(baseUrl = url.toString(), port = server.port, token = "secret-token")
    return OkHttpKernelLifecycle(connection = connection)
  }

  private companion object {
    const val TIMEOUT_SECONDS = 5L
  }
}
