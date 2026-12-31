@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.data.space

import com.jupydroid.app.domain.model.Space
import com.jupydroid.app.domain.port.ServerConnection
import com.jupydroid.app.domain.port.ServerLauncher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope

/**
 * What the four `SpaceServer` suites share: the recording log, the launcher double that can fail,
 * die or outlive its stop, and the one [SpaceServer] builder they all start from.
 *
 * A base class rather than copied helpers because what is shared is stateful: every run's
 * `install`/`start` order, the reported Running flags, the spare kernels a run claimed or retired,
 * and the launcher whose exit a test triggers by hand.
 */
open class SpaceServerFixture {
  internal val installedThenStarted = mutableListOf<String>()
  internal val recordingLog = RecordingSpaceLifecycleLog()
  internal val reported = mutableListOf<Boolean>()
  internal val retiredSpares = mutableListOf<BareKernel>()
  internal var prestarts = 0

  internal fun TestScope.server(
    launcher: RecordingServerLauncher,
    prestart: (suspend (ServerConnection) -> BareKernel)? = null,
    retire: (suspend (ServerConnection, BareKernel) -> Unit)? = null,
  ) = SpaceServer(
    SpaceServerSetup(
      space = SPACE,
      installSpace = { installedThenStarted += "install" },
      launcher = launcher,
      watchScope = backgroundScope,
      reportRunning = { reported += it },
    ),
    log = recordingLog,
    spareKernel = spareKernelOf(prestart, retire),
  )

  private fun spareKernelOf(
    prestart: (suspend (ServerConnection) -> BareKernel)?,
    retire: (suspend (ServerConnection, BareKernel) -> Unit)?,
  ): SpareKernelLifecycle? = prestart?.let { start ->
    SpareKernelLifecycle(
      start = { connection ->
        prestarts++
        start(connection)
      },
      shutdown = { connection, kernel ->
        retiredSpares += kernel
        retire?.invoke(connection, kernel)
      },
    )
  }

  internal inner class RecordingServerLauncher(
    private val failWith: Exception? = null,
    /** Simulates the first server process dying; the one started after it survives. */
    private val diesAfterFirstStart: Boolean = false,
    /** Holds [stop] open until [releaseStop] - the window a real stop's shutdown takes. */
    private val holdsStop: Boolean = false,
    /** Simulates a stop that outlived its timeout: the process is kept rather than reported gone. */
    private val survivesStop: Boolean = false,
  ) : ServerLauncher {
    var startCount = 0
      private set

    override suspend fun start(space: Space): ServerConnection {
      failWith?.let { throw it }
      installedThenStarted += "start"
      startCount++
      exited = CompletableDeferred() // a fresh process, which has not exited yet
      return ServerConnection(baseUrl = "http://127.0.0.1:8888/", port = 8888, token = "t")
    }

    var stopCount = 0
      private set

    private var exited = CompletableDeferred<Unit>()

    /** The process leaving on its own, as an idle server does. */
    fun exit() {
      exited.complete(Unit)
    }

    private val stopReleased = CompletableDeferred<Unit>()

    /** Lets a [holdsStop] launcher finish its stop. */
    fun releaseStop() {
      stopReleased.complete(Unit)
    }

    override suspend fun stop() {
      stopCount++
      if (holdsStop) stopReleased.await()
      if (survivesStop) return
      exit()
    }

    override fun isRunning(): Boolean = !exited.isCompleted &&
      startCount > when (diesAfterFirstStart) {
        true -> 1
        false -> 0
      }

    override suspend fun awaitExit() = exited.await()
  }

  private companion object {
    val SPACE = Space(id = "space-1", name = "One", kernels = emptyList())
  }
}
