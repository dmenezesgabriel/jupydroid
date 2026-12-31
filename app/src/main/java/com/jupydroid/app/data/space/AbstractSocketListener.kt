package com.jupydroid.app.data.space

import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.LocalSocketAddress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * One abstract-namespace listening socket for a service a Space's processes reach by name.
 *
 * The bind, per-connection dispatch and close are the platform mechanics every such service shares:
 * closing a listening socket does not wake a thread parked in `accept()`, so [close] cancels the
 * loop, connects to itself to wake `accept()`, joins the loop, and only then closes the listener -
 * measured on `SM-X216B` as `Address already in use` on the next bind otherwise
 * (`SpawnSocketBindingDeviceTest`).
 *
 * ```
 * AbstractSocketListener("jupydroid-keyring-base", "keyring socket", ::serve).listenIn(scope, log)
 * ```
 */
internal class AbstractSocketListener(
  private val socketName: String,
  private val stage: String,
  private val serve: suspend (LocalSocket) -> Unit,
) {
  fun listenIn(scope: CoroutineScope, log: SpaceLifecycleLog = SpaceLifecycleLog.Silent): SpawnSocket? {
    val server = runCatching { LocalServerSocket(socketName) }.getOrElse {
      log.failed("$stage '$socketName' could not bind; no service until the next start", it)
      return null
    }
    val loop = scope.launch { acceptUntilClosed(server) }
    return object : SpawnSocket {
      override suspend fun close() {
        loop.cancel()
        wakeParkedAccept()
        loop.join()
        val closed = runCatching { server.close() }
        closed.onFailure {
          log.failed("$stage '$socketName' would not close", it)
        }
      }
    }
  }

  private fun wakeParkedAccept() {
    runCatching { LocalSocket().use { it.connect(LocalSocketAddress(socketName)) } }
  }

  private fun CoroutineScope.acceptUntilClosed(server: LocalServerSocket) {
    while (isActive) {
      val socket = acceptedOrNull(server) ?: return
      if (!isActive) {
        socket.close()
        return
      }
      serveInBackground(socket)
    }
  }

  private fun CoroutineScope.serveInBackground(socket: LocalSocket) {
    launch { runCatching { serve(socket) } }
  }

  private fun acceptedOrNull(server: LocalServerSocket): LocalSocket? {
    val accepted = runCatching { server.accept() }
    return accepted.getOrNull()
  }
}
