package com.jupydroid.app.data.space

import android.content.Context
import com.jupydroid.app.data.disk.DiskKernelSpecs
import com.jupydroid.app.domain.model.KernelSessionRegistry
import com.jupydroid.app.domain.port.KernelDebugger
import com.jupydroid.app.domain.port.KernelGateway
import com.jupydroid.app.domain.port.KernelSessions
import com.jupydroid.app.domain.port.KernelSpecs
import com.jupydroid.app.domain.port.SpaceRepository

/**
 * One [KernelSockets] per [server] generation, shared by [baseSpaceKernelGateway] and
 * [baseSpaceKernelDebugger] - a `debug_request` reuses the identical per-session socket
 * `execute`/`complete`/`history` already share, rather than opening a second one.
 */
fun baseSpaceKernelSockets(server: SpaceServer): PerRunningServer<KernelSockets> =
  PerRunningServer(server) { connection ->
    KernelSockets(
      opener = OkHttpKernelSocketOpener(connection),
      // The lifecycle gets the same log: a shutdown that found the session already gone is the
      // one thing it reports rather than raises, and on device that line is the only account of it.
      // A session that suits the Space's spare kernel binds it rather than starting one (ADR-0080).
      lifecycle = SpareBindingKernelLifecycle(
        server = OkHttpKernelLifecycle(connection, log = LogcatSpaceLifecycleLog),
        claimSpare = server::claimSpareKernel,
        retireSpare = server::retireSpare,
        log = LogcatSpaceLifecycleLog,
      ),
      // The same tag the rest of the runtime reports under, so a stall is one filter to read:
      // `adb logcat -s JupydroidSpace`. Without this the execute path is silent, which is why
      // three sightings of the stall produced no diagnosis. See [KernelLog].
      log = LogcatSpaceLifecycleLog,
    )
  }

/**
 * The gateway backed by a real kernel over [sockets] - registered into [registry] so the Running
 * panel's list and shutdown reach the same sessions this hands to notebooks.
 */
fun baseSpaceKernelGateway(sockets: PerRunningServer<KernelSockets>, registry: KernelSessionRegistry): KernelGateway =
  BaseSpaceKernelGateway(
    sharedSockets = sockets,
    gatewayFor = { RealKernelGateway(it, log = LogcatSpaceLifecycleLog) },
    registry = registry,
    log = LogcatSpaceLifecycleLog,
  )

/** The sessions port over the same [sockets] and [registry] - the Running panel's own view. */
fun baseSpaceKernelSessions(
  sockets: PerRunningServer<KernelSockets>,
  registry: KernelSessionRegistry,
): KernelSessions = BaseSpaceKernelSessions(sockets, registry)

/** The kernelspec catalogue over the same [sockets] - live `GET api/kernelspecs`, [whenStopped] when not. */
fun baseSpaceKernelSpecs(sockets: PerRunningServer<KernelSockets>, whenStopped: KernelSpecs): KernelSpecs =
  BaseSpaceKernelSpecs(sockets, whenStopped)

/** The debugger backed by DAP over the same kernel session's control channel, over [sockets]. */
fun baseSpaceKernelDebugger(sockets: PerRunningServer<KernelSockets>): KernelDebugger = BaseSpaceKernelDebugger(
  sharedSockets = sockets,
  debuggerFor = { RealKernelDebugger(it) },
)

/**
 * Every Space's kernelspecs as its disk holds them, its default the one its Settings last saved
 * while the catalogue still lists it. One instance answers a stopped Space's picker, the home's
 * Settings, and the default each server start passes, so all three name the same kernel.
 */
fun spaceKernelSpecsOnDisk(context: Context, spaceRepository: SpaceRepository): KernelSpecs = DiskKernelSpecs(
  spacesDir(context),
  storedDefaultKernelOf = { space -> spaceRepository.storedSettingsOf(space).defaultKernel },
)
