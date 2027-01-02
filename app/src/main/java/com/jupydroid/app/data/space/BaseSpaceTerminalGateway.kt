package com.jupydroid.app.data.space

import com.jupydroid.app.domain.port.ServerConnection
import com.jupydroid.app.domain.port.TerminalEvent
import com.jupydroid.app.domain.port.TerminalGateway
import com.jupydroid.app.domain.port.TerminalSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow

/**
 * The terminal gateway for the base Space's server, rebuilt whenever that server is replaced.
 *
 * ```
 * BaseSpaceTerminalGateway(
 *   server = spaceServers(context, scope)!!.server(BASE_SPACE.id),
 *   gatewayFor = { RealTerminalGateway(OkHttpTerminalSocketOpener(it), OkHttpTerminalLifecycle(it)) },
 * )
 * ```
 *
 * **Thinner than [BaseSpaceKernelGateway], and the difference is the protocol's rather than a
 * shortcut.** That class has to track which server issued which session, because a stale kernel
 * session fails as an undebuggable `404` on a websocket upgrade. A terminal needs none of that
 * bookkeeping: its name is the server's own, a replaced server lists no terminals at all, and an
 * attach to a name the new server never minted is refused by `TermSocket.get` and surfaces as
 * [TerminalEvent.Ended] carrying that 404 - which is a truthful answer rather than a protocol
 * error leaking. Adding a registry here would be inventing a state the wire already reports.
 */
class BaseSpaceTerminalGateway(server: SpaceServer, gatewayFor: (ServerConnection) -> TerminalGateway) :
  TerminalGateway {
  private val live = PerRunningServer(server, gatewayFor)

  /** Starts the Space if it is not up: asking for a terminal is asking for the runtime. */
  override suspend fun open(cwd: String?): TerminalSession = live.get().open(cwd)

  /**
   * The terminals of the server that is *already* running, and none where none is.
   *
   * It must not start one. A screen asking what is open must not be what boots a seven-second
   * runtime - and the honest answer for a stopped server is that it holds no terminals, which is
   * exactly what a freshly started one would have said anyway.
   */
  override suspend fun running(): List<TerminalSession> = live.liveOrNull()?.running().orEmpty()

  /**
   * Reaching the terminal's socket, or the reason it cannot be reached as [TerminalEvent.Ended].
   *
   * A refused `live.get()` - a Space that will not boot - takes the same landing this class's own
   * KDoc gives `TermSocket.get`'s 404: `Ended` is the pane's error channel, where an exception
   * escaping the flow would arrive as a crash on the collect's `repeatOnLifecycle` launch.
   */
  override fun attach(session: TerminalSession): Flow<TerminalEvent> = flow {
    val gateway = liveGatewayOrEnded() ?: return@flow
    emitAll(gateway.attach(session))
  }

  /** The running gateway, or null after [TerminalEvent.Ended] carried the reason there is none. */
  @Suppress("TooGenericExceptionCaught") // a boot refusal's type is the launcher's to choose
  private suspend fun FlowCollector<TerminalEvent>.liveGatewayOrEnded(): TerminalGateway? = try {
    live.get()
  } catch (refused: Exception) {
    if (refused is CancellationException) throw refused
    emit(TerminalEvent.Ended(refused.message ?: "the server did not start"))
    null
  }

  /** Resolves the running server's gateway through [live], booting it on first use. */
  override suspend fun send(session: TerminalSession, text: String) = live.get().send(session, text)

  /** Resolves the running server's gateway through [live], booting it on first use. */
  override suspend fun resize(session: TerminalSession, rows: Int, cols: Int) = live.get().resize(session, rows, cols)

  /**
   * Ends the terminal, and does nothing at all where no server is running.
   *
   * [BaseSpaceKernelGateway]'s rule for the same reason: the shell died with the server the
   * backstop stopped, and booting a runtime to delete a terminal that no longer exists would spend
   * seven seconds and ~130 MB undoing what the lifecycle backstop did.
   */
  override suspend fun close(session: TerminalSession) {
    live.liveOrNull()?.close(session)
  }
}
