package com.jupydroid.app.data.space

import android.net.LocalSocket
import android.net.LocalSocketAddress
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.Executors

/**
 * **The per-Space keyring socket answers a framed request from the Space's side of the abstract
 * namespace**: bind, a same-uid client connect (the real peer-credentials check), request/response
 * round trip into the encrypted store, and a clean close that frees the name for rebinding. A
 * refused peer is closed with no reply before the handler runs.
 */
@RunWith(AndroidJUnit4::class)
class SpaceKeyringServiceDeviceTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext

  // Two threads, not one: the accept loop parks in accept() while each served socket runs in its
  // own launched coroutine, the pairing production's Dispatchers.IO applicationScope gives.
  private val io = Executors.newFixedThreadPool(2).asCoroutineDispatcher()
  private val scope = CoroutineScope(SupervisorJob() + io)
  private val spaceId = "keyring-test-${System.nanoTime()}"
  private val root = File(context.cacheDir, spaceId).apply { mkdirs() }

  @After
  fun cleanUp() {
    scope.cancel()
    io.close()
    root.deleteRecursively()
  }

  @Test
  fun aSameUidClientSetsThenGetsThroughTheSocketAndCloseFreesTheName() = runBlocking {
    val store = SpaceKeyringStore(root, AndroidKeystoreCipher())
    val handler = SpaceKeyringHandler(store)
    val handle = SpaceKeyringService.listenIn(spaceId, scope, handler, SpaceLifecycleLog.Silent)
    assertNotNull("keyring socket '$spaceId' must bind", handle)

    assertEquals(SpaceKeyringResponse.Stored, exchange(SpaceKeyringRequest.Set("service", "user", "secret")))
    assertEquals(SpaceKeyringResponse.Found("secret"), exchange(SpaceKeyringRequest.Get("service", "user")))
    assertEquals(SpaceKeyringResponse.Missing, exchange(SpaceKeyringRequest.Get("service", "absent")))
    assertEquals(SpaceKeyringResponse.Deleted(true), exchange(SpaceKeyringRequest.Delete("service", "user")))
    assertEquals(SpaceKeyringResponse.Deleted(false), exchange(SpaceKeyringRequest.Delete("service", "user")))

    handle?.close()
    val rebound = checkNotNull(SpaceKeyringService.listenIn(spaceId, scope, handler, SpaceLifecycleLog.Silent)) {
      "closing the keyring socket must free its abstract name"
    }
    rebound.close()
  }

  @Test
  fun aRefusedPeerIsClosedWithNoReplyBeforeTheHandlerRuns() = runBlocking {
    val socketName = "jupydroid-keyring-refuse-test-$spaceId"
    var served = false
    val refusals = mutableListOf<PeerAdmission>()
    val handle = refusingListener(socketName, refusals) { served = true }
    assertNotNull("refusing listener must bind", handle)
    try {
      val reply = connectingRead(socketName)
      assertEquals("a refused peer must receive no reply bytes", -1, reply)
      assertFalse("a refused peer must never reach the serve callback", served)
      assertEquals(listOf(PeerAdmission(admitted = false, peerUid = OTHER_UID)), refusals)
    } finally {
      handle?.close()
    }
  }

  private fun refusingListener(
    socketName: String,
    refusals: MutableList<PeerAdmission>,
    onServe: () -> Unit,
  ): SpawnSocket? = AbstractSocketListener(
    socketName = socketName,
    stage = "keyring socket",
    serve = { onServe() },
    admit = { PeerAdmission(admitted = false, peerUid = OTHER_UID) },
    onRefused = { _, admission -> refusals += admission },
  ).listenIn(scope, SpaceLifecycleLog.Silent)

  private fun connectingRead(socketName: String): Int = LocalSocket().use { socket ->
    socket.connect(LocalSocketAddress(socketName))
    val input = socket.inputStream
    input.read()
  }

  private fun exchange(request: SpaceKeyringRequest): SpaceKeyringResponse {
    val address = LocalSocketAddress(SpaceKeyringService.socketNameFor(spaceId))
    return LocalSocket().use { socket ->
      socket.connect(address)
      SpaceKeyringCodec.writeRequest(socket.outputStream, request)
      val response = SpaceKeyringCodec.readResponse(socket.inputStream)
      assertNotNull("a response must arrive", response)
      requireNotNull(response)
    }
  }

  private companion object {
    const val OTHER_UID = 999_999
  }
}
