package com.jupydroid.app.data.space

import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.model.Space
import com.jupydroid.app.domain.port.LanguagePosition
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

/** A spawn factory that answers the [order] in turn and records each server it handed out. */
private class ScriptedSpawner(
  private val order: List<ScriptedLanguageServer>,
  private val servers: MutableList<ScriptedLanguageServer>,
) : (Space) -> ScriptedLanguageServer {
  var spawns = 0
    private set

  @Suppress("UNUSED_PARAMETER")
  override fun invoke(space: Space): ScriptedLanguageServer {
    val server = order[spawns]
    spawns++
    servers += server
    return server
  }
}

/**
 * The server's lifetime, beyond the protocol the contract pins: one process per Space, ended by
 * the Space's Stop or by the last client's close, and a start that a cancelled caller cannot
 * abandon half-way.
 */
class StdioLanguageServerLifetimeTest {
  private val servers = mutableListOf<ScriptedLanguageServer>()

  private fun languageServer(
    requestTimeout: Duration = 30.seconds,
    spawn: (Space) -> ScriptedLanguageServer = { ScriptedLanguageServer().also(servers::add) },
  ) = scriptedStdioLanguageServer(servers, requestTimeout, spawn)

  @Test
  fun stopAll_sendsShutdownThenExitAndTheProcessIsGone() = runBlocking {
    val server = ScriptedLanguageServer().also(servers::add)
    val languageServer = languageServer { server }
    languageServer.capabilities(BASE_SPACE)
    languageServer.stopAll()

    val methods = methodsOf(server)
    assertTrue(methods.indexOf("shutdown") < methods.indexOf("exit"))
    assertFalse(server.isAlive)
  }

  @Test
  fun stopAll_whenNeverStarted_doesNothing() = runBlocking {
    languageServer().stopAll()
    assertTrue(servers.isEmpty())
  }

  /**
   * A per-Space Stop is the Space's own control: it ends that Space's server gracefully and leaves
   * every other Space's alone, and the next ask for the stopped Space starts a fresh process rather
   * than answering on the dead one.
   */
  @Test
  fun stop_endsOnlyThatSpacesServer_andTheNextAskRespawnsIt() = runBlocking {
    val other = Space(id = "other", name = "Other", kernels = emptyList())
    val bySpace = mutableMapOf<String, MutableList<ScriptedLanguageServer>>()
    val languageServer = languageServer(spawn = spawningInto(bySpace))
    languageServer.capabilities(BASE_SPACE)
    languageServer.capabilities(other)
    val baseServers = bySpace.getValue(BASE_SPACE.id)
    val otherServers = bySpace.getValue(other.id)

    languageServer.stop(BASE_SPACE)

    assertOnlyBaseStopped(baseServers.single(), otherServers.single())
    languageServer.completion(BASE_SPACE, URI, LanguagePosition(0, 0))
    assertEquals("the next ask starts a fresh process", 2, baseServers.size)
    assertEquals("the other Space keeps its one server", 1, otherServers.size)
  }

  @Test
  fun stop_whenNeverStarted_doesNothing() = runBlocking {
    languageServer().stop(BASE_SPACE)
    assertTrue(servers.isEmpty())
  }

  /**
   * A start is atomic: a caller cancelled mid-handshake leaves the server registered, so the next
   * ask uses it rather than spawning a second process. `NotebookDiagnostics.keepSynced` cancels
   * its previous sync on every state change (`collectLatest`), and cancelling a start half-way
   * used to leave one `pylsp` pair unregistered and start another.
   */
  @Suppress("InjectDispatcher") // The test blocks its own thread waiting for the start; it needs a real one.
  @Test
  fun aCancelledStart_registersTheServer_andTheNextAskUsesIt() = runBlocking {
    val scripted = ScriptedLanguageServer()
    scripted.replyDelayMs = 500
    val spawner = ScriptedSpawner(listOf(scripted, ScriptedLanguageServer()), servers)
    val languageServer = languageServer(spawn = spawner)
    val start = launch(Dispatchers.Default) { capabilitiesQuietly(languageServer) }
    awaitInitialize(scripted)
    start.cancelAndJoin()

    val items = languageServer.completion(BASE_SPACE, URI, LanguagePosition(0, 0))

    assertEquals(2, items.size)
    assertEquals("a cancelled start must not spawn a second server", 1, spawner.spawns)
    assertEquals(1, servers.size)
  }

  /** A stop of base is the graceful pair, base's process gone and the other Space's untouched. */
  private fun assertOnlyBaseStopped(base: ScriptedLanguageServer, other: ScriptedLanguageServer) {
    val methods = methodsOf(base)
    val shutdown = methods.indexOf("shutdown")
    val exit = methods.indexOf("exit")
    assertTrue("stop must be the graceful shutdown then exit", shutdown < exit)
    assertFalse("stopping base must end base's server", base.isAlive)
    assertTrue("stopping base must leave other's server alone", other.isAlive)
  }

  /** A spawn factory that keeps every server it made for a Space, so a respawn is visible. */
  private fun spawningInto(
    bySpace: MutableMap<String, MutableList<ScriptedLanguageServer>>,
  ): (Space) -> ScriptedLanguageServer = { space ->
    val servers = bySpace[space.id] ?: mutableListOf<ScriptedLanguageServer>().also { bySpace[space.id] = it }
    ScriptedLanguageServer().also { servers += it }
  }

  /** A start a test cancels: its cancellation is the point, so the refusal is not the assertion. */
  private suspend fun capabilitiesQuietly(languageServer: StdioLanguageServer) {
    runCatching { languageServer.capabilities(BASE_SPACE) }
  }

  private suspend fun awaitInitialize(server: ScriptedLanguageServer) = withTimeout(5.seconds) {
    while (!initializeSent(server)) delay(10)
  }

  private fun initializeSent(server: ScriptedLanguageServer): Boolean {
    val sent = server.sent("initialize")
    return sent.isNotEmpty()
  }

  /** The `method` each frame carries, in wire order - the order a stop must keep. */
  private fun methodsOf(server: ScriptedLanguageServer): List<String> {
    val frames = server.snapshot()
    return frames.mapNotNull(::methodName)
  }

  private fun methodName(frame: JsonObject): String? {
    val method = frame["method"] ?: return null
    val primitive = method.jsonPrimitive
    return primitive.content
  }

  private companion object {
    const val URI = "file:///home/jupydroid/test.py"
  }
}
