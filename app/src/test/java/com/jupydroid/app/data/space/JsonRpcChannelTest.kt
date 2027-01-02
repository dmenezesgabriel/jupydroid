package com.jupydroid.app.data.space

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.InputStream
import java.io.OutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import kotlin.concurrent.thread
import kotlin.time.Duration.Companion.seconds

/** [JsonRpcChannel]'s notification buffering, independent of which consumer collects them. */
class JsonRpcChannelTest {
  /**
   * The reader routes a server notification before any collector exists - a diagnostics push can
   * arrive before the pump or a probe subscribes, and it must wait there rather than vanish.
   */
  @Test
  fun aNotificationBeforeAnyCollectorStarts_isDeliveredToTheFirstCollector() = runBlocking {
    val received = notificationRoutedBeforeCollector()

    assertEquals("window/logMessage", methodOf(received))
  }

  /** Starts a channel whose server sends one notification before it answers the first request. */
  private suspend fun notificationRoutedBeforeCollector(): JsonObject {
    val clientWrites = PipedOutputStream()
    val serverReads = PipedInputStream(clientWrites)
    val serverWrites = PipedOutputStream()
    val clientReads = PipedInputStream(serverWrites)
    val server = scriptedServer(serverReads, serverWrites)
    val channel = JsonRpcChannel(clientReads, clientWrites)
    try {
      channel.request("test/beforeCollector", buildJsonObject {})
      return firstNotification(channel)
    } finally {
      channel.close()
      server.join(1_000)
    }
  }

  private fun scriptedServer(serverReads: InputStream, serverWrites: OutputStream) = thread(
    isDaemon = true,
    name = "jsonrpc-test-server",
  ) {
    LspFraming.readFrame(serverReads)
    LspFraming.writeFrame(serverWrites, notificationFrame("window/logMessage").toString())
    LspFraming.writeFrame(serverWrites, """{"jsonrpc":"2.0","id":1,"result":{}}""")
  }

  private suspend fun firstNotification(channel: JsonRpcChannel): JsonObject {
    val notifications = channel.notifications
    return withTimeout(2.seconds) { notifications.first() }
  }

  private fun methodOf(frame: JsonObject): String {
    val element = frame["method"] ?: return ""
    val primitive = element.jsonPrimitive
    return primitive.content
  }
}
