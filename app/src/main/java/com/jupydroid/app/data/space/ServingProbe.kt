package com.jupydroid.app.data.space

import com.jupydroid.app.domain.port.ServerConnection
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/**
 * **Whether a server whose runtime file has appeared is answering yet.**
 *
 * `jupyter_server` writes `jpserver-<pid>.json` in `start_app`, before it starts its event loop, and
 * awaits every extension's start hook in the loop's first callback
 * (`usr/lib/python3.12/site-packages/jupyter_server/serverapp.py` `write_server_info_file`,
 * `_post_start`). The port is therefore listening while the single-threaded loop serves nothing
 * until the last hook - `jupyter_server_mcp` here - returns. `GET api/status` is the runtime's own
 * answer to "are you serving": only a loop that runs can reply to it (ADR-0193).
 *
 * One attempt is bounded by [attemptTimeout], never OkHttp's default read timeout: a blocked loop
 * then costs the start one short wait rather than ten seconds, and the caller retries.
 *
 * ```
 * val probe = ServingProbe(OkHttpClient())
 * if (probe.answers(connection)) { /* the server is serving */ }
 * ```
 */
internal class ServingProbe(
  client: OkHttpClient,
  attemptTimeout: Duration = ATTEMPT_TIMEOUT,
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
  /** [client]'s own configuration, with this class's one addition: a budget per attempt. */
  private val boundedClient: OkHttpClient

  init {
    val builder = client.newBuilder()
    builder.callTimeout(attemptTimeout.inWholeMilliseconds, TimeUnit.MILLISECONDS)
    boundedClient = builder.build()
  }

  /** True only for a `2xx`: the token is the one the server was started with, so an error is not "yet". */
  suspend fun answers(server: ServerConnection): Boolean = withContext(ioDispatcher) { attempt(server) }

  /** One request, ended by its own budget; anything that is not a 2xx answer is "not yet". */
  private fun attempt(server: ServerConnection): Boolean {
    val request = requestTo(server)
    val call = boundedClient.newCall(request)
    return runCatching {
      val response = call.execute()
      response.use { it.isSuccessful }
    }.getOrDefault(false)
  }

  private fun requestTo(server: ServerConnection): Request {
    val builder = Request.Builder()
    builder.url(statusUrl(server))
    builder.header("Authorization", "token ${server.token}")
    return builder.build()
  }

  /** The runtime writes `http://127.0.0.1:<port>/`, so `api/status` hangs off its base url. */
  private fun statusUrl(server: ServerConnection): HttpUrl {
    val baseUrl = server.baseUrl
    val base = baseUrl.toHttpUrl()
    val builder = base.newBuilder()
    builder.addPathSegments(STATUS_PATH)
    return builder.build()
  }

  private companion object {
    const val STATUS_PATH = "api/status"
    val ATTEMPT_TIMEOUT = 1.seconds
  }
}
