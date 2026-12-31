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
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.Executors

/**
 * **The per-Space keyring socket answers a framed request from the Space's side of the abstract
 * namespace**: bind, a client connect, request/response round trip into the encrypted store, and
 * a clean close that frees the name for rebinding.
 */
@RunWith(AndroidJUnit4::class)
class SpaceKeyringServiceDeviceTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val io = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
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
  fun setThenGetRoundTripsThroughTheSocketAndFreesTheNameOnClose() = runBlocking {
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
    val rebound = SpaceKeyringService.listenIn(spaceId, scope, handler, SpaceLifecycleLog.Silent)
    assertNotNull("closing the keyring socket must free its abstract name", rebound)
    rebound?.close()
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
}
