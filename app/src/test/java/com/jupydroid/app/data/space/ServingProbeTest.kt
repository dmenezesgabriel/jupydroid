package com.jupydroid.app.data.space

import com.jupydroid.app.domain.port.ServerConnection
import kotlinx.coroutines.runBlocking
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import mockwebserver3.junit4.MockWebServerRule
import okhttp3.OkHttpClient
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.net.ServerSocket
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * **A server is serving when `GET api/status` comes back**, not when its process has bound a port:
 * `jupyter_server` writes its runtime file before the extension start hooks finish, so a socket
 * accepts a request seconds before the event loop reads it (the shipped rootfs's `serverapp.py`
 * `start_app` writes the file, `_post_start` awaits the hooks).
 *
 * A physical port with nobody behind it stands in for the blocked loop: the attempt has to end on
 * its own budget, or one probe would wait out OkHttp's ten-second read timeout and the start would
 * be no better than the file it replaced.
 */
class ServingProbeTest {
  @get:Rule val serverRule = MockWebServerRule()

  private val probe = ServingProbe(OkHttpClient(), attemptTimeout = 200.milliseconds)

  /** The contract's one query: a 200 from `api/status` with the server's own token. */
  @Test
  fun anAnsweredStatusIsServing() = runBlocking {
    val server = serverRule.server
    server.dispatcher = AnsweringMockServer()

    assertTrue(probe.answers(connectionTo(server.port)))

    val request = server.takeRequest(5, TimeUnit.SECONDS)!!
    val target = request.target
    val method = request.method
    val headers = request.headers
    assertTrue(target, target.startsWith("/api/status"))
    assertTrue(method, method == "GET")
    assertTrue(headers["Authorization"], headers["Authorization"] == "token $TOKEN")
  }

  /** A loop that answered with an error has not served this app: keep waiting on a healthy start. */
  @Test
  fun anAnsweredErrorIsNotServing() = runBlocking {
    val server = serverRule.server
    server.enqueue(MockResponse(code = 503))

    assertFalse(probe.answers(connectionTo(server.port)))
  }

  /** The blocked loop's shape: accepted, read, and never answered before the attempt's budget ends. */
  @Test
  fun aRequestPastTheAttemptBudgetIsNotServing() = runBlocking {
    val server = serverRule.server
    server.dispatcher = SilentServer()
    val begin = TimeSource.Monotonic.markNow()

    assertFalse(probe.answers(connectionTo(server.port)))

    assertTrue("the attempt took ${begin.elapsedNow()}", begin.elapsedNow() < 2.seconds)
  }

  /** The runtime file named a port nothing holds, which is the first moment of a start. */
  @Test
  fun aPortNobodyListensOnIsNotServing() = runBlocking {
    val closed = ServerSocket(0).use { it.localPort }

    assertFalse(probe.answers(connectionTo(closed)))
  }

  private fun connectionTo(port: Int) =
    ServerConnection(baseUrl = "http://127.0.0.1:$port/", port = port, token = TOKEN)

  /** Holds a request past the probe's budget, then answers it, the way a blocked event loop does. */
  private class SilentServer : Dispatcher() {
    override fun dispatch(request: RecordedRequest): MockResponse {
      Thread.sleep(HOLD_MILLIS)
      return MockResponse(code = 200)
    }
  }

  private companion object {
    const val TOKEN = "serving-probe-token"
    const val HOLD_MILLIS = 1_000L
  }
}
