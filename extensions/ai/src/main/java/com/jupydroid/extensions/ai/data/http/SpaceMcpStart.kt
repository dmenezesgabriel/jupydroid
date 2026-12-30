package com.jupydroid.extensions.ai.data.http

import com.jupydroid.extension.api.SpaceServerEndpoint
import com.jupydroid.extensions.ai.data.logcat.ChatSocketLog
import com.jupydroid.extensions.ai.data.logcat.chatFailureFields
import kotlinx.coroutines.CoroutineDispatcher
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody

/** The status `POST api/mcp/start` answers when it has scheduled the on-demand MCP load. */
private const val HTTP_ACCEPTED = 202

/** The status an already-loaded server may answer to the same request. */
private const val HTTP_OK = 200

/**
 * `POST api/mcp/start`, asking the server to begin loading its MCP extension now that a chat is
 * open. Best effort: a refusal or failure is logged, and the agent session's own wait still
 * triggers and bounds the load (ADR-0242).
 */
internal suspend fun requestMcpStart(
  server: SpaceServerEndpoint,
  client: OkHttpClient,
  ioDispatcher: CoroutineDispatcher,
  log: ChatSocketLog,
  chatPath: String,
) {
  val answer = runCatching {
    client.callWithToken(server, ioDispatcher) { base ->
      val builder = base.newBuilder()
      val path = builder.addPathSegments("api/mcp/start")
      val start = url(path.build())
      start.post(ByteArray(0).toRequestBody())
    }
  }.getOrElse { failure -> return log.reached("chat.mcp.start.failed", chatFailureFields(chatPath, failure)) }
  if (answer.code == HTTP_ACCEPTED || answer.code == HTTP_OK) return
  log.reached("chat.mcp.start.failed", chatFailureFields(chatPath, http = answer.code))
}
