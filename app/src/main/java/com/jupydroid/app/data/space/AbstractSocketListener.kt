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
 * The bind, admission, per-connection dispatch and close are the platform mechanics every such
 * service shares: closing a listening socket does not wake a thread parked in `accept()`, so
 * [close] cancels the loop, connects to itself to wake `accept()`, joins the loop, and only then
 * closes the listener - measured on `SM-X216B` as `Address already in use` on the next bind
 * otherwise (`SpawnSocketBindingDeviceTest`).
 *
 * [admit] runs on the accept loop before [serve] ever sees a socket: a refused connection gets
 * [onRefused] and is closed with no reply. The default admits every connection, which is what the
 * sibling-proot spawn socket keeps; the keyring service passes a same-uid gate (ADR-0247).
 *
 * ```
 * AbstractSocketListener("jupydroid-keyring-base", "keyring socket", ::serve).listenIn(scope, log)
 * ```
 */
internal class AbstractSocketListener(
  private val socketName: String,
  private val stage: String,
  private val serve: suspend (LocalSocket) -> Unit,
  private val admit: (LocalSocket) -> PeerAdmission = { PeerAdmission(admitted = true, peerUid = null) },
  private val onRefused: (LocalSocket, PeerAdmission) -> Unit = { _, _ -> },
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
      admitAndServe(socket)
    }
  }

  private fun CoroutineScope.admitAndServe(socket: LocalSocket) {
    val admission = admit(socket)
    if (admission.admitted) {
      serveInBackground(socket)
      return
    }
    onRefused(socket, admission)
    socket.close()
  }

  private fun CoroutineScope.serveInBackground(socket: LocalSocket) {
    launch { runCatching { serve(socket) } }
  }

  private fun acceptedOrNull(server: LocalServerSocket): LocalSocket? {
    val accepted = runCatching { server.accept() }
    return accepted.getOrNull()
  }
}
