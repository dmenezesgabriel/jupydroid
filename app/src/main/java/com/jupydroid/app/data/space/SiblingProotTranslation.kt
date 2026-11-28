package com.jupydroid.app.data.space

import com.jupydroid.app.domain.port.SiblingProotLaunch
import com.jupydroid.app.domain.port.SiblingProotRefusal
import java.io.File

/**
 * The argv a `PD_PROOT_BIN` client sent, turned into the host-side [SiblingProotLaunch] the
 * launcher spawns.
 *
 * Three rules, in one place because they are one security boundary - **the guest must not name a
 * path the Space cannot see**:
 *
 * 1. Path-bearing options (`--rootfs`, `--bind` sources) name paths **inside the Space root**,
 *    and translate to `<spaceDir><in-root path>`; a normalized result outside the Space is a
 *    [SiblingProotRefusal], and so is an in-Space name that does not exist. The host paths in
 *    [HOST_PASSTHROUGH] are the only exception: `/dev`, `/proc`, `/sys` bind the *real* ones -
 *    what pd's baseline binds ask for, and what a sibling proot can actually give.
 * 2. Guest-side options (`--cwd`, `--change-id`, `--kernel-release`, and the no-arg flags) pass
 *    through untouched: proot reads them against the container rootfs it is handed.
 * 3. Everything else is refused by name. `-p` needs proot's port translation - the surface
 *    ADR-0181 keeps out - and `-q` an emulator the APK does not ship; a flag never met is refused
 *    rather than silently forwarded, because forwarding is how a request reaches a host path the
 *    translation never checked.
 *
 * `--kill-on-exit` is always appended: the service has no other way to reap a guest's children
 * once its proot exits (`TwoSpacesAtOnceDeviceTest` measured the orphan tree otherwise).
 *
 * The argv shape this reads is proot-distro's `PD_PROOT_BIN` contract
 * (`commands/login/proot_cmd.py` build_proot_args @ f8abdd9957f80586fb184fdd7d558950b8e641db):
 * options first, guest command last; `--rootfs=.` resolved against the client's own cwd.
 */
object SiblingProotTranslation {

  fun toLaunch(request: SiblingSpawnRequest, spaceDir: File, ptySlavePath: String?): SiblingProotLaunch {
    val scan = scanArgv(request, spaceDir)
    val root = scan.rootfs
    val command = scan.command
    if (root == null || command == null) {
      throw SiblingProotRefusal("the request names no ${if (root == null) "--rootfs" else "command"}")
    }
    val hostRootfs = inSpace(root, request.cwd, spaceDir)
    if (!hostRootfs.isDirectory) throw SiblingProotRefusal("rootfs '$root' is not a directory in the Space")
    // The guest's own libc picks its preload set here - the one spawn point `login`,
    // `run`, `exec` and every build RUN step share, so the policy is stated once.
    val guestShims = GuestPreloadPolicy.forGuest(hostRootfs, spaceDir)
    return SiblingProotLaunch(
      rootfsPath = hostRootfs.path,
      prootArgs = scan.prootArgs + guestShims.prootArgs + "--kill-on-exit",
      command = command,
      env = request.env + guestShims.env,
      ptySlavePath = ptySlavePath,
    )
  }

  /** The argv walk: options first, the first bare word opening the guest command. */
  private class ArgvScan(val rootfs: String?, val prootArgs: List<String>, val command: List<String>?)

  private fun scanArgv(request: SiblingSpawnRequest, spaceDir: File): ArgvScan {
    var rootfs: String? = null
    val prootArgs = mutableListOf<String>()
    var i = 0
    while (i < request.argv.size && request.argv[i].startsWith("-")) {
      val option = ArgvOption(request.argv[i], request.argv.getOrNull(i + 1))
      when (option.name) {
        in ROOTFS_FLAGS -> rootfs = option.requiredValue("names no rootfs")
        in BIND_FLAGS -> prootArgs += option.asBind(request.cwd, spaceDir)
        in PASSTHROUGH -> prootArgs += option.forwarded()
        else -> throw option.refusal()
      }
      i += option.consumed
    }
    val command = request.argv.subList(i, request.argv.size).takeIf { it.isNotEmpty() }
    return ArgvScan(rootfs, prootArgs, command)
  }

  /**
   * One option, whether `--flag=v` or `--flag v`; [next] is the would-be separate value. A
   * separate value is only an argument when the flag is one that takes one - so `--verbose x`
   * opens the command at `x`, not swallows it.
   */
  private class ArgvOption(arg: String, next: String?) {
    val raw = arg
    val name = arg.substringBefore("=")
    private val inline = if ('=' in arg) arg.substringAfter("=") else null
    private val separate = next.takeIf { inline == null && name in VALUE_FLAGS }
    val consumed = if (separate == null) 1 else 2
    val value = inline ?: separate

    fun requiredValue(what: String): String = value ?: throw SiblingProotRefusal("'$raw' $what")

    /** The option as proot should see it: the `--flag=v` raw, or the `-f v` pair rebuilt. */
    fun forwarded(): List<String> = if (inline != null) listOf(raw) else listOfNotNull(name, separate)

    /** `--bind=<src[:dst]>` - the source per rule 1, the guest-side destination untouched. */
    fun asBind(cwd: String, spaceDir: File): List<String> {
      val spec = requiredValue("names no bind")
      val src = spec.substringBefore(":")
      val dst = spec.substringAfter(":", "")
      val source = if (src in HOST_PASSTHROUGH) {
        src
      } else {
        inSpace(src, cwd, spaceDir).also {
          if (!it.exists()) throw SiblingProotRefusal("bind source '$src' does not exist in the Space")
        }.path
      }
      val bind = source + if (dst.isEmpty()) "" else ":$dst"
      return if (inline != null) listOf("$name=$bind") else listOf(name, bind)
    }

    /** Named rather than forwarded - see rule 3. `-p` gets its own message: its need is known. */
    fun refusal(): SiblingProotRefusal = when (name) {
      "-p", "--port-forward" ->
        SiblingProotRefusal("'$raw' asks for port redirection, which a sibling proot has no namespace for")
      else -> SiblingProotRefusal("'$raw' is not an option the sibling spawn honours")
    }
  }

  /**
   * [path] as it resolves under the Space: absolute in-root names land under [spaceDir],
   * relative ones under the client's [cwd] first. Anything normalizing outside the Space is a
   * refusal - `..` is the only escape an in-root path has.
   */
  private fun inSpace(path: String, cwd: String, spaceDir: File): File {
    val inRoot = if (path.startsWith("/")) path else "$cwd/$path"
    val host = File(spaceDir, normalizeInRoot(inRoot).removePrefix("/")).canonicalFile
    val inside = host == spaceDir.canonicalFile || host.path.startsWith(spaceDir.canonicalFile.path + File.separator)
    if (!inside) throw SiblingProotRefusal("'$path' resolves outside the Space")
    return host
  }

  /** `.`/`..` resolved lexically, `..` at the root clamping there - an in-root path cannot climb out of its root. */
  private fun normalizeInRoot(path: String): String {
    val out = ArrayDeque<String>()
    path.split("/").forEach { seg ->
      when (seg) {
        "", "." -> Unit
        ".." -> out.removeLastOrNull()
        else -> out.addLast(seg)
      }
    }
    return "/" + out.joinToString("/")
  }

  /** Bind sources handed to the real host - pd's baseline (`--bind=/dev` and friends). */
  private val HOST_PASSTHROUGH = setOf(
    "/dev", "/proc", "/sys",
    "/dev/null", "/dev/zero", "/dev/full", "/dev/random", "/dev/urandom",
    "/dev/pts", "/dev/ptmx", "/dev/tty",
  )

  /** Flags with an argument, either `-w /` or `--cwd=/` - everything else here takes none. */
  private val VALUE_FLAGS = setOf(
    "-r", "--rootfs", "-w", "--cwd", "-b", "--bind", "-i", "--change-id",
    "-K", "--kernel-release", "-v", "--verbose", "-q", "--qemu", "--port-forward",
  )

  /** Honoured as sent - guest-side or proot-behaviour options, none of which name a host path. */
  private val PASSTHROUGH = setOf(
    "-w", "--cwd", "-i", "--change-id", "-K", "--kernel-release",
    "-0", "-v", "--verbose", "--kill-on-exit", "--link2symlink", "-L", "--sysvipc", "--mixed-mode",
  )

  private val ROOTFS_FLAGS = setOf("-r", "--rootfs")
  private val BIND_FLAGS = setOf("-b", "--bind")
}
