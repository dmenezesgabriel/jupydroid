package com.jupydroid.app.data.space

import com.jupydroid.app.data.disk.writeTextAtomically
import java.io.File
import java.security.MessageDigest
import java.util.Base64
import java.util.Locale

/**
 * The keyring a Space's Python `keyring` plugin reads and writes: one encrypted file per
 * `(service, username)` pair under the app's private keyring directory.
 *
 * The filename is the SHA-256 of the pair so no file name or path is user input; the file's text
 * is Base64 of the cipher's output and never the plaintext.
 *
 * ```
 * SpaceKeyringStore(File(filesDir, "space-keyrings/base"), cipher).get("google-colab-cli", "oauth_token")
 * ```
 */
interface KeyringSecretStore {
  fun get(service: String, username: String): String?

  fun set(service: String, username: String, password: String)

  fun delete(service: String, username: String): Boolean
}

class SpaceKeyringStore(
  private val rootDirectory: File,
  private val cipher: KeyringCipher,
) : KeyringSecretStore {
  override fun get(service: String, username: String): String? {
    val file = secretFile(service, username)
    if (!file.isFile) return null
    val encrypted = Base64.getDecoder().decode(file.readText())
    return cipher.decrypt(encrypted)
  }

  override fun set(service: String, username: String, password: String) {
    val file = secretFile(service, username)
    check(rootDirectory.isDirectory || rootDirectory.mkdirs()) {
      "could not create keyring directory '$rootDirectory'"
    }
    val encrypted = cipher.encrypt(password)
    file.writeTextAtomically(Base64.getEncoder().encodeToString(encrypted))
  }

  override fun delete(service: String, username: String): Boolean {
    val file = secretFile(service, username)
    return file.delete()
  }

  private fun secretFile(service: String, username: String): File =
    File(rootDirectory, sha256Hex("$service\u0000$username"))

  private fun sha256Hex(text: String): String {
    val digest = MessageDigest.getInstance("SHA-256").digest(text.toByteArray(Charsets.UTF_8))
    return digest.joinToString("") { byte -> String.format(Locale.ROOT, "%02x", byte) }
  }
}
