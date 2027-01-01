package com.jupydroid.app.data.space

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.security.KeyStore
import javax.crypto.AEADBadTagException
import javax.crypto.SecretKey

/**
 * **Android Keystore backs the Space keyring, measured on the device**: a generated AES-GCM key
 * lives under AndroidKeyStore, encrypt/decrypt round trips only with its tag intact, every
 * encryption carries a fresh IV, and the stored keyring file never contains the plaintext.
 */
@RunWith(AndroidJUnit4::class)
class AndroidKeystoreCipherDeviceTest {
  private val context = InstrumentationRegistry.getInstrumentation().targetContext
  private val alias = "jupydroid-keyring-test-${System.nanoTime()}"
  private val cipher = AndroidKeystoreCipher(alias)

  @After
  fun deleteTestAlias() {
    val store = KeyStore.getInstance(KEYSTORE)
    store.load(null)
    if (store.containsAlias(alias)) store.deleteEntry(alias)
  }

  @Test
  fun theKeyIsInAndroidKeyStoreAndRoundTrips() {
    val encrypted = cipher.encrypt("google-oauth-token-✓")

    val store = KeyStore.getInstance(KEYSTORE)
    store.load(null)
    assertTrue("the cipher's key alias must exist in AndroidKeyStore", store.containsAlias(alias))
    val key = store.getKey(alias, null)
    assertNotNull("the key at '$alias' must be a SecretKey", key as? SecretKey)
    assertEquals("google-oauth-token-✓", cipher.decrypt(encrypted))
  }

  @Test
  fun eachEncryptionUsesAFreshIvAndCarriesNoPlaintext() {
    val first = cipher.encrypt("token-secret")
    val second = cipher.encrypt("token-secret")

    assertFalse("two encryptions must not repeat the IV and ciphertext", first.contentEquals(second))
    val rendered = String(first, Charsets.ISO_8859_1)
    assertFalse("ciphertext must not contain the plaintext", rendered.contains("token-secret"))
  }

  @Test
  fun aTamperedCiphertextFailsAuthentication() {
    val encrypted = cipher.encrypt("token-secret")
    val tampered = encrypted.copyOf()
    tampered[tampered.size - 1] = (tampered[tampered.size - 1].toInt() xor 1).toByte()

    assertThrowsAeadFailure { cipher.decrypt(tampered) }
  }

  @Test
  fun aStoredKeyringFileHoldsOnlyCiphertextAndReadsBack() {
    val root = File(context.cacheDir, "keystore-keyring-test-${System.nanoTime()}").apply { mkdirs() }
    try {
      val store = SpaceKeyringStore(root, cipher)
      store.set("google-colab-cli", "oauth_token", "oauth-secret-value")

      assertEquals("oauth-secret-value", store.get("google-colab-cli", "oauth_token"))
      val listed = root.listFiles()
      val present = listed.orEmpty()
      val files = present.filter { it.isFile }
      assertEquals("one secret file expected", 1, files.size)
      val storedFile = files.single()
      val stored = storedFile.readText()
      assertFalse("the keyring file must not hold plaintext", stored.contains("oauth-secret-value"))
      val plaintext = "oauth-secret-value".toByteArray()
      val rawBytes = 12 + plaintext.size + 16
      assertEquals("stored bytes must be the ciphertext's Base64", ((rawBytes + 2) / 3) * 4, stored.length)
    } finally {
      root.deleteRecursively()
    }
  }

  private fun assertThrowsAeadFailure(block: () -> Unit) {
    try {
      block()
    } catch (_: AEADBadTagException) {
      return
    }
    throw AssertionError("tampered ciphertext must fail the GCM tag check")
  }

  private companion object {
    const val KEYSTORE = "AndroidKeyStore"
  }
}
