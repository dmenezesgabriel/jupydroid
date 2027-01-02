package com.jupydroid.app.data.space

/**
 * What protects a stored keyring secret at rest: the app's Android Keystore AES-GCM key in
 * production, a deterministic reversible substitute in JVM tests that cannot reach the platform.
 *
 * ```
 * AndroidKeystoreCipher().encrypt("token")   // IV || ciphertext + GCM tag
 * ```
 */
interface KeyringCipher {
  fun encrypt(plaintext: String): ByteArray

  fun decrypt(ciphertext: ByteArray): String
}
