package com.jupydroid.app.data.space

import android.content.Context
import android.net.LocalSocket
import android.os.Process
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import java.io.File

/**
 * The per-Space keyring socket, named `jupydroid-keyring-<spaceId>` in Android's abstract
 * namespace, which a Space's Python keyring plugin reaches as `\0<name>` verbatim: one framed
 * request in, one framed response out, closed after each call (ADR-0247).
 *
 * Every accepted connection must carry this app's uid: the admission gate reads
 * `LocalSocket.peerCredentials.uid` in the listener before the handler can see the socket, so a
 * different app's connection is closed with no reply and logged with only its Space and uid.
 *
 * ```
 * SpaceKeyringService.listenIn(spaceId, scope, handler, LogcatSpaceLifecycleLog)
 * ```
 */
internal object SpaceKeyringService {
  fun socketNameFor(spaceId: String): String = "$SOCKET_PREFIX$spaceId"

  fun listenIn(
    spaceId: String,
    scope: CoroutineScope,
    handler: SpaceKeyringHandler,
    log: SpaceLifecycleLog,
  ): SpawnSocket? {
    val gate = SameUidPeerGate<LocalSocket>(Process.myUid(), ::peerUidOf)
    return AbstractSocketListener(
      socketName = socketNameFor(spaceId),
      stage = "keyring socket",
      serve = { socket -> serve(socket, handler) },
      admit = { socket -> gate.check(socket) },
      onRefused = { _, admission ->
        log.reached(KEYRING_PEER_REFUSED, keyringPeerRefusalFields(spaceId, admission.peerUid))
      },
    ).listenIn(scope, log)
  }

  private fun serve(socket: LocalSocket, handler: SpaceKeyringHandler): Unit = socket.use {
    val request = SpaceKeyringCodec.readRequest(it.inputStream) ?: return@use
    val response = handler.handle(request)
    SpaceKeyringCodec.writeResponse(it.outputStream, response)
  }

  private fun peerUidOf(socket: LocalSocket): Int {
    val credentials = socket.peerCredentials
    return credentials.uid
  }

  private const val SOCKET_PREFIX = "jupydroid-keyring-"
  private const val KEYRING_PEER_REFUSED = "keyring.peer.refused"
}

/**
 * Binds one keyring socket per running Space and closes a departing Space's socket before binding
 * another, the lifecycle the spawn socket keeps: every Space keyring is reachable only while its
 * Space's terminal can run a command.
 *
 * ```
 * JupyterSpaceServers(...).watchSpaceKeyrings(context, applicationScope)
 * ```
 */
internal fun JupyterSpaceServers.watchSpaceKeyrings(
  context: Context,
  watchScope: CoroutineScope,
  log: SpaceLifecycleLog = LogcatSpaceLifecycleLog,
) {
  val cipher = AndroidKeystoreCipher()
  val keyringRoot = File(context.filesDir, KEYRING_DIRECTORY)
  val sockets = SpaceSpawnSockets(
    open = { spaceId ->
      val store = SpaceKeyringStore(File(keyringRoot, spaceId), cipher)
      SpaceKeyringService.listenIn(spaceId, watchScope, SpaceKeyringHandler(store), log)
    },
    log = log,
  )
  watchScope.launch {
    running.collect { ids -> sockets.sync(ids) }
  }
}

private const val KEYRING_DIRECTORY = "space-keyrings"
