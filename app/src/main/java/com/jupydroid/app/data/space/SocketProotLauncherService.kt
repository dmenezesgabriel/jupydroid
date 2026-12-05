package com.jupydroid.app.data.space

import android.content.Context
import android.net.LocalServerSocket
import android.net.LocalSocket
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
 */
fun JupyterSpaceServers.watchSiblingProotSpawns(context: Context, watchScope: CoroutineScope, nativeLibraryDir: File) {
  val services = mutableMapOf<String, AutoCloseable>()
  watchScope.launch {
    running.collect { ids -> syncSpawnServices(context, nativeLibraryDir, services, ids) }
  }
}

/** One service per Space that came up, and none for a Space that went down. */
private fun CoroutineScope.syncSpawnServices(
  context: Context,
  nativeLibraryDir: File,
  services: MutableMap<String, AutoCloseable>,
  ids: Set<String>,
) {
  services.keys.filter { it !in ids }.forEach { services.remove(it)?.close() }
  ids.filter { it !in services }.forEach { id ->
    services[id] = SocketProotLauncherService(
      socketName = SocketProotLauncherService.socketNameFor(id),
      spaceDir = spaceDirIn(spacesDir(context), id),
      launcher = ProotSiblingLauncher(nativeLibraryDir),
    ).listenIn(this)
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
   * Runs the accept loop on [scope]'s IO dispatcher until closed - a Space's `running` window
   * ([AndroidBaseSpace]'s watcher) is the service's lifetime. [server] is taken already bound so
   * the name is connectable before this returns, never racing a first client.
   *
   * The handle's `close` ends the loop: `accept()` cannot be coroutine-cancelled - only closing
   * its socket unblocks it - so the close is what frees the name, and it happens first.
   */
  fun listenIn(scope: CoroutineScope, server: LocalServerSocket = LocalServerSocket(socketName)): AutoCloseable {
    val loop = scope.launch(Dispatchers.IO) { acceptUntilClosed(server) }
    return AutoCloseable {
      runCatching { server.close() }
      loop.cancel()
    }
  }

  /** The accept loop itself; `accept()` throwing is the handle's close landing under it, not a fault. */
  private fun CoroutineScope.acceptUntilClosed(server: LocalServerSocket) {
    while (isActive) {
      val socket = runCatching { server.accept() }.getOrElse { break }
      serveInBackground(socket)
    }
  }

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
