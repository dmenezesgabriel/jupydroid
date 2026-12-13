package com.jupydroid.app.data.space

import com.jupydroid.app.domain.port.ServerConnection
import mockwebserver3.MockWebServer
import mockwebserver3.junit4.MockWebServerRule
import org.junit.Rule
import java.util.concurrent.TimeUnit

/**
 * What the three suites driving [OkHttpKernelLifecycle] share: a real loopback server, the client
 * pointed at it, and the request it answered.
 *
 * A base class rather than a copied three-field setup, because the token and the URL derivation are
 * the two things a change to the client's construction would move in every suite at once.
 */
open class OkHttpKernelFixture {
  @get:Rule val serverRule = MockWebServerRule()

  internal fun takeRequest() = serverRule.server.takeRequest(TIMEOUT_SECONDS, TimeUnit.SECONDS)!!

  internal fun lifecycle(server: MockWebServer = serverRule.server) = OkHttpKernelLifecycle(
    connection = ServerConnection(
      baseUrl = server.url("/").toString(),
      port = server.port,
      token = "secret-token",
    ),
  )
}

internal const val TIMEOUT_SECONDS = 5L

/** A session model as the server sends one back, for the tests that assert on the request. */
internal const val KERNEL_SESSION = """{"id":"session-1","kernel":{"id":"k1","name":"python3"}}"""

/**
 * A full `Session.IModel` row as `GET api/sessions` returns one
 * (`session/session.ts:381-390`) - the POST-side [KERNEL_SESSION] above can stay minimal
 * because `start` only reads two fields of it.
 */
internal const val KERNEL_SESSION_JSON =
  """{"id":"session-1","name":"Analysis.ipynb","path":"reports/Analysis.ipynb",""" +
    """"type":"notebook","kernel":{"id":"k1","name":"python3"}}"""

/**
 * `GET api/kernelspecs`' shape (`kernelspecs/handlers.py:65-89`): `spec` is the kernel.json
 * verbatim - `display_name` and `language` are the two fields the picker needs of it.
 */
internal const val KERNELSPECS_JSON =
  """{"default":"python3","kernelspecs":{""" +
    """"python3":{"name":"python3","spec":{"argv":["python"],"display_name":"Python 3",""" +
    """"language":"python","metadata":{"debugger":true}},"resources":{}},""" +
    """"pypy3":{"name":"pypy3","spec":{"argv":["python"],"display_name":"PyPy 3",""" +
    """"language":"python"},"resources":{}}}}"""
