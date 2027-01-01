package com.jupydroid.app.data.space

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The one-place dispatch from a decoded keyring request to the store: each operation answers its
 * own response kind, and a store failure travels back to the Space's plugin as [Failed] prose.
 */
class SpaceKeyringHandlerTest {
  private val store = RecordingStore()
  private val handler = SpaceKeyringHandler(store)

  @Test
  fun getReturnsTheStoredSecretOrMissing() {
    store.secret = "stored-token"

    assertEquals(SpaceKeyringResponse.Found("stored-token"), handler.handle(SpaceKeyringRequest.Get("s", "u")))
    store.secret = null
    assertEquals(SpaceKeyringResponse.Missing, handler.handle(SpaceKeyringRequest.Get("s", "u")))
  }

  @Test
  fun setStoresThePasswordAndAnswersStored() {
    val response = handler.handle(SpaceKeyringRequest.Set("s", "u", "p"))

    assertEquals(SpaceKeyringResponse.Stored, response)
    assertEquals("s\u0000u\u0000p", store.lastCall)
  }

  @Test
  fun deleteReportsWhetherSomethingWasRemoved() {
    store.wasPresent = true

    assertEquals(SpaceKeyringResponse.Deleted(true), handler.handle(SpaceKeyringRequest.Delete("s", "u")))
    store.wasPresent = false
    assertEquals(SpaceKeyringResponse.Deleted(false), handler.handle(SpaceKeyringRequest.Delete("s", "u")))
  }

  @Test
  fun aStoreFailureBecomesAFailedResponseWithItsMessage() {
    store.failure = IllegalStateException("keystore key was wiped")

    val response = handler.handle(SpaceKeyringRequest.Get("s", "u"))

    assertTrue(response is SpaceKeyringResponse.Failed)
    val failed = response as SpaceKeyringResponse.Failed
    val message = failed.message
    assertTrue(message.contains("keystore key was wiped"))
  }

  private class RecordingStore : KeyringSecretStore {
    var secret: String? = null
    var wasPresent = false
    var failure: Exception? = null
    var lastCall: String? = null

    override fun get(service: String, username: String): String? = refuseOr { secret }

    override fun set(service: String, username: String, password: String) = refuseOr {
      lastCall = "$service\u0000$username\u0000$password"
    }

    override fun delete(service: String, username: String): Boolean = refuseOr { wasPresent }

    private fun <T> refuseOr(body: () -> T): T {
      failure?.let { throw it }
      return body()
    }
  }
}
