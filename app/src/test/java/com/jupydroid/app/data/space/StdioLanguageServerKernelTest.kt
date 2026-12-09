package com.jupydroid.app.data.space

import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.port.LanguagePosition
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * What the port tells a server, and which server a document's ask reaches: one server per
 * (Space, kernel) so a notebook resolves against its own kernel's interpreter, and the settings
 * frame that names it before the document is opened.
 */
private const val PROBE_URI = "file:///home/jupydroid/test.py"

class StdioLanguageServerKernelTest {
  private val servers = mutableListOf<ScriptedLanguageServer>()

  /**
   * A server's settings are its own: a notebook's kernel selects the interpreter, so the frame
   * that names it must reach the server before the first document is opened on it.
   */
  @Test
  fun aServersSettings_areSentAfterTheHandshake_andBeforeTheFirstDocument() = runBlocking {
    val settings = buildJsonObject { put("marker", "venv") }
    val languageServer = scriptedStdioLanguageServer(servers, settings = { settings })

    languageServer.changeDocument(BASE_SPACE, PROBE_URI, "x = 1\n", kernel = "venv")
    val server = servers.single()
    waitUntil { openedOn(server) }

    val frames = server.snapshot()
    val methods = frames.mapNotNull { frame -> frame.methodName() }
    assertTrue(
      "settings must precede the document: $methods",
      methods.indexOf("workspace/didChangeConfiguration") < methods.indexOf("textDocument/didOpen"),
    )
    val configuration = server.sent("workspace/didChangeConfiguration")
    val frame = configuration.single()
    assertEquals(settings, frame.parameterObject("settings"))
  }

  /** An empty settings object is not a frame - a server with nothing told keeps its defaults. */
  @Test
  fun noSettings_sendNoConfigurationFrame() = runBlocking {
    scriptedStdioLanguageServer(servers).changeDocument(BASE_SPACE, PROBE_URI, "x = 1\n")

    val server = servers.single()
    val frames = server.sent("workspace/didChangeConfiguration")
    assertTrue(frames.isEmpty())
  }

  /** Two kernels are two interpreters, so each gets its own process and its own settings. */
  @Test
  fun twoKernels_getTwoServers_eachToldItsOwnSettings() = runBlocking {
    val asked = mutableListOf<String?>()
    val languageServer = scriptedStdioLanguageServer(servers, settings = { kernel -> settingsForKernel(kernel, asked) })

    languageServer.changeDocument(BASE_SPACE, PROBE_URI, "x = 1\n", kernel = "base")
    languageServer.changeDocument(BASE_SPACE, PROBE_URI, "x = 2\n", kernel = "venv")
    waitUntil { servers.size == 2 && openedOn(servers[1]) }

    assertEquals(2, servers.size)
    assertEquals(listOf("base", "venv"), asked)
    val second = servers[1]
    val configuration = second.sent("workspace/didChangeConfiguration")
    val frame = configuration.single()
    val sent = frame.parameterObject("settings")
    assertEquals("venv", textOf(sent["kernel"]))
  }

  /** A kernel change moves the document: the old server hears `didClose`, never a third server. */
  @Test
  fun aKernelChange_closesTheDocumentOnTheOldServersProcess() = runBlocking {
    val languageServer = scriptedStdioLanguageServer(servers)

    languageServer.changeDocument(BASE_SPACE, PROBE_URI, "x = 1\n", kernel = "base")
    languageServer.changeDocument(BASE_SPACE, PROBE_URI, "x = 2\n", kernel = "venv")
    val old = servers[0]
    waitUntil { servers.size == 2 && closedOn(old) }

    val closes = old.sent("textDocument/didClose")
    assertEquals(listOf(PROBE_URI), closes.map { frame -> frame.didCloseUri() })
    assertEquals(2, servers.size)
    // The text stays unopened on the old server, so the mark it would push cannot come back.
    val changes = old.sent("textDocument/didChange")
    assertTrue(changes.isEmpty())
  }

  /** An ask about a document goes to the server its last sync named, not to the Space's first one. */
  @Test
  fun anAsk_goesToTheKernelsOwnServer() = runBlocking {
    val languageServer = scriptedStdioLanguageServer(servers)

    languageServer.changeDocument(BASE_SPACE, PROBE_URI, "import os\nos.\n", kernel = "venv")
    languageServer.completion(BASE_SPACE, PROBE_URI, LanguagePosition(1, 3))
    val server = servers.single()
    waitUntil { askedForCompletion(server) }

    assertTrue(askedForCompletion(server))
  }

  /** What a settings provider answers for [kernel], recording the ask. */
  private fun settingsForKernel(kernel: String?, asked: MutableList<String?>): JsonObject {
    asked += kernel
    return buildJsonObject { put("kernel", kernel.orEmpty()) }
  }

  /** The uri a `didClose` frame names. */
  private fun JsonObject.didCloseUri(): String {
    val opened = parameterObject("textDocument")
    return textOf(opened["uri"]).orEmpty()
  }

  /** This frame's `params` entry under [key], read once so a test does not chain through the wire. */
  private fun JsonObject.parameterObject(key: String): JsonObject {
    val parameters = this["params"] as JsonObject
    return parameters[key] as JsonObject
  }

  /** A JSON value's text, or null when it is not a primitive. */
  private fun textOf(element: JsonElement?): String? = (element as? JsonPrimitive)?.content

  /** Whether [server] has opened any document yet. */
  private fun openedOn(server: ScriptedLanguageServer): Boolean {
    val opens = server.sent("textDocument/didOpen")
    return opens.isNotEmpty()
  }

  /** Whether [server] has heard the document close. */
  private fun closedOn(server: ScriptedLanguageServer): Boolean {
    val closes = server.sent("textDocument/didClose")
    return closes.isNotEmpty()
  }

  /** Whether [server] has answered a completion ask. */
  private fun askedForCompletion(server: ScriptedLanguageServer): Boolean {
    val asks = server.sent("textDocument/completion")
    return asks.isNotEmpty()
  }

  /** This frame's method, or null for a reply. */
  private fun JsonObject.methodName(): String? = (this["method"] as? JsonPrimitive)?.content

  private fun waitUntil(condition: () -> Boolean) {
    val deadline = System.currentTimeMillis() + 5_000
    while (!condition()) {
      check(System.currentTimeMillis() < deadline) { "condition never arrived" }
      Thread.sleep(10)
    }
  }
}
