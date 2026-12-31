package com.jupydroid.app.data.space

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-256-GCM through Android's Keystore: the key is generated inside the platform keystore and
 * never leaves it, so the Space's keyring file only ever holds a per-encryption IV followed by
 * ciphertext and its authentication tag (ADR-0244).
 *
 * ```
 * AndroidKeystoreCipher().encrypt("oauth-token")   // 12-byte IV || ciphertext
 * ```
 */
class AndroidKeystoreCipher(private val alias: String = DEFAULT_ALIAS) : KeyringCipher {
  override fun encrypt(plaintext: String): ByteArray = synchronized(LOCK) {
    val cipher = Cipher.getInstance(TRANSFORMATION)
    cipher.init(Cipher.ENCRYPT_MODE, secretKey())
    val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
    cipher.iv + ciphertext
  }

  override fun decrypt(ciphertext: ByteArray): String = synchronized(LOCK) {
    require(ciphertext.size > IV_BYTES) {
      "keyring ciphertext is ${ciphertext.size} bytes; expected more than the $IV_BYTES-byte IV"
    }
    val iv = ciphertext.copyOfRange(0, IV_BYTES)
    val body = ciphertext.copyOfRange(IV_BYTES, ciphertext.size)
    val cipher = Cipher.getInstance(TRANSFORMATION)
    cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(TAG_BITS, iv))
    String(cipher.doFinal(body), Charsets.UTF_8)
  }

  private fun secretKey(): SecretKey {
    val keyStore = KeyStore.getInstance(KEYSTORE).apply { load(null) }
    val existing = keyStore.getKey(alias, null) as? SecretKey
    if (existing != null) return existing
    return generateKey()
  }

  private fun generateKey(): SecretKey {
    val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
    val specification = KeyGenParameterSpec.Builder(
      alias,
      KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
    )
      .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
      .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
      .setKeySize(KEY_BITS)
      .build()
    generator.init(specification)
    return generator.generateKey()
  }

  private companion object {
    const val DEFAULT_ALIAS = "jupydroid-space-keyring"
    const val KEYSTORE = "AndroidKeyStore"
    const val TRANSFORMATION = "AES/GCM/NoPadding"
    const val IV_BYTES = 12
    const val TAG_BITS = 128
    const val KEY_BITS = 256

    /** Key generation is a check-then-create; one lock keeps two first commands from racing. */
    val LOCK = Any()
  }
}
