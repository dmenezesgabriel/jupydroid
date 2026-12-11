package com.jupydroid.app.domain.port

import kotlinx.coroutines.flow.Flow

/**
 * A guest command to run under a fresh, **sibling** proot - one spawned by the app beside the
 * Space's own proot, never inside it, because a ptraced process cannot ptrace (measured on
 * SM-X216B: the inner proot's `ptrace(TRACEME)` is refused).
 *
 * Everything here is already host-side: [rootfsPath] and every bind source in [prootArgs] name
 * real paths, translated by whoever built the request - the Space's `run` is not involved. The
 * spawned proot is handed [prootArgs] + [command] verbatim, so the option set a caller may reach
 * is exactly what the launcher chose to translate, nothing wider.
 *
 * [ptySlavePath] - a `/dev/pts/N` the client allocated - replaces pipes as the guest's stdio when
 * present: the client keeps the master and talks to the guest through the kernel, so no stdio
 * [SiblingProotEvent]s ever flow. The guest is attached to the slave but not made its controlling
 * terminal (Java cannot setsid/TIOCSCTTY), so `^C` on the master reaches it only as an explicit
 * [SiblingProotProcess.signal] the client forwards.
 */
data class SiblingProotLaunch(
  /** The spawned proot's `-r`: the container rootfs on the host filesystem. */
  val rootfsPath: String,
  /** proot options, binary and `-r` excluded: binds, `-w`, `-i`/`--change-id`, `--cwd`. */
  val prootArgs: List<String>,
  /** The guest argv - what runs inside [rootfsPath]. */
  val command: List<String>,
  /** The guest's whole environment - the client exports what proot would have inherited. */
  val env: Map<String, String>,
  /** A `/dev/pts/N` to attach as the guest's stdio; null means pipes. */
  val ptySlavePath: String? = null,
)

/**
 * What comes back from a launched guest, in the three kinds the socket relays. [Exited] is
 * always last; under a pty neither byte kind appears - the kernel carries them.
 */
sealed interface SiblingProotEvent {
  /** One chunk of the guest's stdout. */
  class Stdout(val bytes: ByteArray) : SiblingProotEvent

  /** One chunk of the guest's stderr. */
  class Stderr(val bytes: ByteArray) : SiblingProotEvent

  /** The guest exited; [exitCode] is its status. Terminal. */
  data class Exited(val exitCode: Int) : SiblingProotEvent
}

/**
 * One guest process running under a sibling proot.
 *
 * `destroy` is the client-gone path: SIGTERM to the proot, which exits and - because every
 * sibling spawn runs `--kill-on-exit` - sweeps the guest's children. A SIGKILL ends them too,
 * through `PTRACE_O_EXITKILL` (`tools/proot/patches/exitkill.patch`), but only a signal proot
 * handles lets the guest close what it was writing.
 */
interface SiblingProotProcess {
  /** One chunk of the guest's stdin - meaningless once [SiblingProotLaunch.ptySlavePath] was set. */
  fun write(bytes: ByteArray)

  /** EOF on the guest's stdin. */
  fun closeStdin()

  /** A client-forwarded signal, delivered to the proot the same kernel numbering the client used. */
  fun signal(signal: Int)

  /** Ends the guest and the proot over it; idempotent. */
  fun destroy()

  /** The guest's output then its exit, completing after [SiblingProotEvent.Exited]. */
  fun events(): Flow<SiblingProotEvent>
}

/**
 * Spawns guest processes under sibling proots - the app's half of the container mechanism
 * `proot-distro` orchestrates inside the Space, which cannot nest a proot of its own.
 * `ProotSiblingLauncher` is the real one; the socket service decodes and translates, this port
 * is the spawn it delegates to.
 */
interface SiblingProotLauncher {
  /**
   * Starts [launch]'s guest and returns its handle; the process is already running.
   *
   * @throws SiblingProotRefusal for a request the launch cannot honour (a path outside the
   *   Space, an option that needs a namespace). The refusal is an answer, not a crash: the
   *   service relays its message to the client as the guest's stderr.
   */
  fun launch(launch: SiblingProotLaunch): SiblingProotProcess
}

/** Why a sibling spawn was refused - [message] is written back to the client as guest stderr. */
class SiblingProotRefusal(message: String) : Exception(message)
