package com.jupydroid.app.data.space

import android.content.Context
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.ParcelFileDescriptor
import android.system.Os
import com.jupydroid.app.domain.port.SiblingProotLauncher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileDescriptor

/**
 * A running Space's spawn socket stays open while it runs: the Space's `PD_PROOT_BIN` shim
 * connects to `jupydroid-proot-<id>` to ask the app for a sibling proot - the only container
 * mechanism, since a tracee cannot trace ([SocketProotLauncherService], ADR-0183). The socket
 * dies with the server because every Space process that could reach it dies with it.
 *
 * ```
 * spaceServers(context, scope, …)   // opens one on each start and closes it on each stop
 * ```
 */
fun JupyterSpaceServers.watchSiblingProotSpawns(
  context: Context,
  watchScope: CoroutineScope,
  nativeLibraryDir: File,
  log: SpaceLifecycleLog = LogcatSpaceLifecycleLog,
) {
  val sockets = SpaceSpawnSockets(
    open = { id ->
      SocketProotLauncherService(
        socketName = SocketProotLauncherService.socketNameFor(id),
        spaceDir = spaceDirIn(spacesDir(context), id),
        launcher = ProotSiblingLauncher(nativeLibraryDir),
      ).listenIn(watchScope, log)
    },
    log = log,
  )
  watchScope.launch {
    running.collect { ids -> sockets.sync(ids) }
  }
}

/** A running Space's spawn socket. [close] returns only once its accept loop has ended. */
internal interface SpawnSocket {
  suspend fun close()
}

/**
 * One spawn socket per running Space, and none for a Space that went down.
 *
 * **It never throws**, and that is the whole point of its existence: the collector that drives it
 * runs on `applicationScope`, where a throw is the process. A name the platform still holds used
 * to arrive as an `IOException` from a constructor inside that collector, and the app died on the
 * Stop→Run that produced it (`docs/architecture.md`'s `GAP-233`). Here a socket that will not open
 * or close is reported through [log] and the rest carry on.
 *
 * A departing Space is closed **before** the next one opens, in one step, so the name it held is
 * free - with a close that waits for the accept loop - before any bind can ask for it.
 *
 * ```
 * SpaceSpawnSockets(open = { id -> serviceFor(id).listenIn(scope, log) }).sync(setOf("base"))
 * ```
 */
internal class SpaceSpawnSockets(
  private val open: suspend (spaceId: String) -> SpawnSocket?,
  private val log: SpaceLifecycleLog = SpaceLifecycleLog.Silent,
) {
  private val sockets = mutableMapOf<String, SpawnSocket>()

  /** What the running set is now: the departed closed first, then the arrived opened. */
  suspend fun sync(ids: Set<String>) {
    val known = sockets.keys
    for (spaceId in known.toList()) {
      if (spaceId !in ids) closeDeparted(spaceId)
    }
    for (spaceId in ids) {
      if (spaceId !in sockets) openArrived(spaceId)
    }
  }

  private suspend fun closeDeparted(spaceId: String) {
    val socket = sockets.remove(spaceId) ?: return
    runCatching { socket.close() }.onFailure {
      log.failed("spawn socket for Space $spaceId would not close", it)
    }
  }

  private suspend fun openArrived(spaceId: String) {
    val socket = runCatching { open(spaceId) }.getOrElse {
      log.failed("spawn socket for Space $spaceId would not open", it)
      return
    }
    // A refusal is the opener's to report; the Space keeps running without a spawn point until
    // its next start, which is better than the process ending over one.
    if (socket == null) return
    sockets[spaceId] = socket
  }
}

/**
 * The per-Space spawn point: an abstract-namespace unix socket the Space's `PD_PROOT_BIN` shim
 * connects to, one [SiblingSpawnSession] per connection.
 *
 * **Abstract, not filesystem** (`<space>/run/proot.sock` was the original shape): on minSdk 32
 * the only `LocalServerSocket` listens in the abstract namespace - `Os.bind` to a filesystem
 * path needs `android.system.UnixSocketAddress`, which is a hidden API. The abstract name
 * `jupydroid-proot-<spaceId>` scopes the service to its Space just the same, a client in the
 * Space reaches it verbatim (proot does not translate `sun_path`s that begin with NUL), and
 * there is no stale socket file to clean up after a killed server.
 *
 * The pty hand-off is SCM_RIGHTS: after the header, a client that asked for `pty` sends one byte
 * carrying the slave's fd, which is resolved to its `/dev/pts/N` name for [SiblingProotLaunch] -
 * Java cannot attach an fd to a child's stdio, but it can attach the node that fd names.
 */
class SocketProotLauncherService(
  private val socketName: String,
  private val spaceDir: File,
  private val launcher: SiblingProotLauncher,
) {
  /**
   * Binds the Space's name and runs the accept loop on [scope]'s IO dispatcher until [SpawnSocket.close].
   *
   * **A name the platform still holds is an answer, not a throw.** The bind happens here, inside a
   * `runCatching`, so an `IOException` reaches [log] and returns null - the Space keeps running
   * without a spawn point until its next start. Binding in a default argument, as this did, put
   * that throw straight into the collector on `applicationScope`, and the app died with it.
   *
   * [SpawnSocket.close] cancels and **joins** the loop, which is what frees the name: closing a
   * listening socket does not wake a thread parked in `accept()` (the parked call keeps the socket
   * alive), so the close wakes it with a self-connection first. Measured on `SM-X216B`: a close that
   * returns while `accept()` is parked leaves the next bind answering `Address already in use`.
   */
  internal fun listenIn(scope: CoroutineScope, log: SpaceLifecycleLog = SpaceLifecycleLog.Silent): SpawnSocket? {
    val server = runCatching { LocalServerSocket(socketName) }.getOrElse {
      log.failed(
        "spawn socket '$socketName' could not bind; no sibling spawn until the next start",
        it,
      )
      return null
    }
    val loop = scope.launch(Dispatchers.IO) { acceptUntilClosed(server) }
    return object : SpawnSocket {
      override suspend fun close() {
        // Cancelled before the wake, so the loop ends on the wake connection instead of serving it.
        loop.cancel()
        wakeParkedAccept()
        loop.join()
        runCatching { server.close() }.onFailure {
          log.failed("spawn socket '$socketName' would not close", it)
        }
      }
    }
  }

  /**
   * Makes a parked `accept()` return, so the loop can see the cancellation and end.
   *
   * A self-connection to the abstract name is the mechanism: Linux does not interrupt a thread
   * blocked in `accept()` when another thread closes the listening socket, and the blocked call
   * holds the socket - so the name stays bound and the next bind is refused. It fails only when
   * nothing is listening any more, which is the loop having already ended: no wake needed.
   */
  private fun wakeParkedAccept() {
    runCatching { LocalSocket().use { it.connect(LocalSocketAddress(socketName)) } }
  }

  /** The accept loop itself; `accept()` throwing is the handle's close landing under it, not a fault. */
  private fun CoroutineScope.acceptUntilClosed(server: LocalServerSocket) {
    while (isActive) {
      val socket = acceptedOrNull(server) ?: return
      // The wake connection is not a client: it exists to end the parked `accept()`.
      if (!isActive) {
        socket.close()
        return
      }
      serveInBackground(socket)
    }
  }

  /** The next connection, or null when the handle's close has landed under `accept()`. */
  private fun acceptedOrNull(server: LocalServerSocket): LocalSocket? = runCatching { server.accept() }.getOrNull()

  /** One connection on its own coroutine, a failure of it confined to that connection. */
  private fun CoroutineScope.serveInBackground(socket: LocalSocket) {
    launch { runCatching { serve(socket) } }
  }

  /** One connection: its header, the optional pty fd, then the session's duplex pump. */
  private suspend fun serve(socket: LocalSocket): Unit = socket.use {
    val request = try {
      SiblingLaunchCodec.readRequest(socket.inputStream)
    } catch (e: MalformedSpawnRequest) {
      refuse(socket, e)
      return
    }
    val ptyPath = ptySlavePathOf(request, socket)
    if (request.pty && ptyPath == null) {
      refuse(socket, MalformedSpawnRequest("the request asked for a pty but no usable slave fd arrived"))
      return
    }
    // shutdownInput - not close - is what wakes a read parked on this socket in the session's
    // inbound pump; closing the fd leaves that read sleeping on the dead file description.
    SiblingSpawnSession(spaceDir, launcher).serve(
      request,
      ptyPath,
      socket.inputStream,
      socket.outputStream,
      socket::shutdownInput,
    )
  }

  /**
   * The pty slave the client passed: one byte carrying the fd, read back as its `/dev/pts/N`
   * name. A client that declared a pty but passes nothing usable gets a refusal, not a launch.
   */
  /** The pty slave's path, read off the socket only when the request asked for a pty. */
  private fun ptySlavePathOf(request: SiblingSpawnRequest, socket: LocalSocket): String? {
    if (!request.pty) return null
    return ptySlaveOf(socket)
  }

  private fun ptySlaveOf(socket: LocalSocket): String? {
    socket.inputStream.read()
    val fd = socket.ancillaryFileDescriptors?.firstOrNull()
    val path = fd?.let(::linkOfDescriptor)
    return path?.takeIf { it.startsWith("/dev/pts/") }
  }

  /** What the handed-over fd names, or null when the readlink itself fails. */
  private fun linkOfDescriptor(fd: FileDescriptor): String? = ParcelFileDescriptor.dup(fd).use { duplicate ->
    runCatching { Os.readlink("/proc/self/fd/${duplicate.fd}") }.getOrNull()
  }

  private fun refuse(socket: LocalSocket, e: MalformedSpawnRequest) {
    SiblingLaunchCodec.writeFrame(socket.outputStream, SiblingFrame.Stderr(e.message!!.toByteArray()))
    SiblingLaunchCodec.writeFrame(socket.outputStream, SiblingFrame.Exited(SiblingSpawnSession.REFUSAL_EXIT))
  }

  companion object {
    /**
     * The abstract-namespace name a Space's shim connects to. The in-space client reaches it as
     * `\0<name>` verbatim - an abstract `sun_path` is not a path proot translates.
     */
    fun socketNameFor(spaceId: String): String = "$SOCKET_PREFIX$spaceId"

    private const val SOCKET_PREFIX = "jupydroid-proot-"
  }
}
