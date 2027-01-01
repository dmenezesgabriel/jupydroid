package com.jupydroid.app.data.space

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import javax.crypto.AEADBadTagException

/**
 * The app's encrypted keyring file store: a Space's service/username pair maps to one hashed file
 * whose bytes are ciphertext only, overwrites replace it, delete reports whether a file was
 * there, and a tampered blob is refused rather than returned.
 */
class SpaceKeyringStoreTest {
  @get:Rule val temporary = TemporaryFolder()

  private val cipher = ReverseCipher()
  private val root: File by lazy { File(temporary.root, "space-keyring") }

  @Test
  fun getOfAnAbsentPairIsNull() {
    assertNull(store().get("google-colab-cli", "oauth_token"))
  }

  @Test
  fun setThenGetReturnsThePlaintext() {
    val store = store()

    store.set("google-colab-cli", "oauth_token", "token-secret")

    assertEquals("token-secret", store.get("google-colab-cli", "oauth_token"))
  }

  @Test
  fun theStoredFileCarriesNoPlaintext() {
    store().set("google-colab-cli", "oauth_token", "token-secret")

    val contents = mutableListOf<String>()
    Files.walk(root.toPath()).use { paths ->
      val matching = paths.filter { Files.isRegularFile(it) }
      val regular = matching.toList()
      regular.forEach { path -> contents += Files.readString(path) }
    }
    assertEquals(1, contents.size)
    val stored = contents.single()
    assertFalse(stored.contains("token-secret"))
  }

  @Test
  fun aSecondSetReplacesTheStoredValue() {
    val store = store()
    store.set("service", "user", "first")

    store.set("service", "user", "second")

    assertEquals("second", store.get("service", "user"))
  }

  @Test
  fun differentServiceOrUsernamePairsAreDifferentFiles() {
    val store = store()
    store.set("service", "user", "one")
    store.set("service", "other", "two")
    store.set("other", "user", "three")

    assertEquals("one", store.get("service", "user"))
    assertEquals("two", store.get("service", "other"))
    assertEquals("three", store.get("other", "user"))
  }

  @Test
  fun deleteReportsWhetherItRemovedAnythingAndRemovesTheValue() {
    val store = store()
    store.set("service", "user", "value")

    assertTrue(store.delete("service", "user"))
    assertNull(store.get("service", "user"))
    assertFalse(store.delete("service", "user"))
  }

  @Test
  fun aTamperedFileIsRefusedRatherThanReturned() {
    val store = store()
    store.set("service", "user", "value")
    val listed = root.listFiles()
    val file = listed?.single() ?: error("expected one keyring file under '$root'")
    val encrypted = java.util.Base64.getDecoder().decode(file.readText())
    encrypted[encrypted.size - 1] = (encrypted[encrypted.size - 1] + 1).toByte()
    file.writeText(java.util.Base64.getEncoder().encodeToString(encrypted))

    assertThrows(AEADBadTagException::class.java) { store.get("service", "user") }
  }

  private fun store(): SpaceKeyringStore = SpaceKeyringStore(root, cipher)

  /**
   * A deterministic bijective stand-in for AES-GCM: its output carries no plaintext substring, and
   * flipping its last byte makes decryption fail the way a GCM tag does.
   */
  private class ReverseCipher : KeyringCipher {
    override fun encrypt(plaintext: String): ByteArray {
      val bytes = plaintext.toByteArray(Charsets.UTF_8)
      val reversed = bytes.reversedArray()
      return reversed + TAG
    }

    override fun decrypt(ciphertext: ByteArray): String {
      val tag = ciphertext.copyOfRange(ciphertext.size - TAG.size, ciphertext.size)
      val valid = ciphertext.size > TAG.size && tag.contentEquals(TAG)
      if (!valid) throw AEADBadTagException("tampered keyring blob")
      val body = ciphertext.copyOfRange(0, ciphertext.size - TAG.size)
      val reversed = body.reversedArray()
      return String(reversed, Charsets.UTF_8)
    }

    private companion object {
      val TAG = byteArrayOf(0x5a, 0x5a)
    }
  }
}
