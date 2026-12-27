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
 * `--kill-on-exit` is always appended: proot then ends a guest's children itself as it exits,
 * before it returns, rather than leaving that moment to the kernel's `PTRACE_O_EXITKILL`
 * (`tools/proot/patches/exitkill.patch`).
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
      throw SiblingProotRefusal("the request names no ${missingName(root)}")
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
      env = launchEnvironment(request.env, guestShims, spaceDir),
      ptySlavePath = ptySlavePath,
    )
  }

  /**
   * The guest's environment plus what the sibling proot itself needs: the shared gnu store is
   * read-only for this proot too, because its shims bind files out of the same store.
   */
  private fun launchEnvironment(
    requested: Map<String, String>,
    guestShims: GuestPreload,
    spaceDir: File,
  ): Map<String, String> {
    val withoutReadOnly = requested - SpaceGnuStore.READ_ONLY_PATHS_VARIABLE
    val store = SpaceGnuStore.beside(spaceDir)
    val readOnly = store.readOnlyPaths()
    val guestEnvironment = withoutReadOnly + guestShims.env
    if (readOnly == null) return guestEnvironment
    return guestEnvironment + (SpaceGnuStore.READ_ONLY_PATHS_VARIABLE to readOnly)
  }

  /** What a refusal names: with no rootfs the request is about that, and otherwise about its command. */
  private fun missingName(root: String?): String {
    if (root == null) return "--rootfs"
    return "command"
  }

  /** The argv walk: options first, the first bare word opening the guest command. */
  private class ArgvScan(val rootfs: String?, val prootArgs: List<String>, val command: List<String>?)

  private fun scanArgv(request: SiblingSpawnRequest, spaceDir: File): ArgvScan {
    var rootfs: String? = null
    val prootArgs = mutableListOf<String>()
    var i = 0
    while (i < request.argv.size && request.argv[i].startsWith("-")) {
      val option = ArgvOption(request.argv[i], request.argv.getOrNull(i + 1))
      when (OPTION_ROLES[option.name]) {
        OptionRole.ROOTFS -> rootfs = option.requiredValue("names no rootfs")
        OptionRole.BIND -> prootArgs += option.asBind(request.cwd, spaceDir)
        OptionRole.PASSTHROUGH -> prootArgs += option.forwarded()
        null -> throw option.refusal()
      }
      i += option.consumed
    }
    val command = request.argv.subList(i, request.argv.size).takeIf { it.isNotEmpty() }
    return ArgvScan(rootfs, prootArgs, command)
  }

  /** Rules 1–3 as roles: an option's name picks one, and a name in none of them is refused. */
  private enum class OptionRole { ROOTFS, BIND, PASSTHROUGH }

  /**
   * One option, whether `--flag=v` or `--flag v`; [next] is the would-be separate value. A
   * separate value is only an argument when the flag is one that takes one - so `--verbose x`
   * opens the command at `x`, not swallows it.
   */
  private class ArgvOption(arg: String, next: String?) {
    val raw = arg
    val name = arg.substringBefore("=")
    private val inline = inlineValueOf(arg)
    private val separate = next.takeIf { inline == null && name in VALUE_FLAGS }
    val consumed = listOfNotNull(name, separate).size
    val value = inline ?: separate

    fun requiredValue(what: String): String = value ?: throw SiblingProotRefusal("'$raw' $what")

    /** The option as proot should see it: the `--flag=v` raw, or the `-f v` pair rebuilt. */
    fun forwarded(): List<String> {
      if (inline != null) return listOf(raw)
      return listOfNotNull(name, separate)
    }

    /** `--bind=<src[:dst]>` - the source per rule 1, the guest-side destination untouched. */
    fun asBind(cwd: String, spaceDir: File): List<String> {
      val spec = requiredValue("names no bind")
      val src = spec.substringBefore(":")
      val dst = spec.substringAfter(":", "")
      val bind = bindSourceOf(src, cwd, spaceDir) + destinationSuffix(dst)
      if (inline != null) return listOf("$name=$bind")
      return listOf(name, bind)
    }

    /** Named rather than forwarded - see rule 3. `-p` gets its own message: its need is known. */
    fun refusal(): SiblingProotRefusal {
      if (name in PORT_FORWARD_FLAGS) {
        return SiblingProotRefusal("'$raw' asks for port redirection, which a sibling proot has no namespace for")
      }
      return SiblingProotRefusal("'$raw' is not an option the sibling spawn honours")
    }
  }

  /**
   * A bind source per rule 1: a host-passthrough name goes as sent, and anything else must resolve
   * inside the Space - a source that is not there is refused rather than handed to proot.
   */
  private fun bindSourceOf(path: String, cwd: String, spaceDir: File): String {
    if (path in HOST_PASSTHROUGH) return path
    val resolved = inSpace(path, cwd, spaceDir)
    if (!resolved.exists()) throw SiblingProotRefusal("bind source '$path' does not exist in the Space")
    return resolved.path
  }

  /** The `--flag=v` value, or null when the option was written as a `-f v` pair. */
  private fun inlineValueOf(arg: String): String? {
    if ('=' !in arg) return null
    return arg.substringAfter("=")
  }

  /** The guest-side destination rides on the bind only when the spec named one. */
  private fun destinationSuffix(destination: String): String {
    val suffix = ":$destination".takeIf { destination.isNotEmpty() }
    return suffix.orEmpty()
  }

  /**
   * [path] as it resolves under the Space: absolute in-root names land under [spaceDir],
   * relative ones under the client's [cwd] first. Anything normalizing outside the Space is a
   * refusal - `..` is the only escape an in-root path has.
   */
  private fun inSpace(path: String, cwd: String, spaceDir: File): File {
    val relative = path.takeIf { !it.startsWith("/") }
    val inRoot = relative?.let { "$cwd/$it" } ?: path
    val host = File(spaceDir, normalizeInRoot(inRoot).removePrefix("/")).canonicalFile
    val inside = host == spaceDir.canonicalFile || host.path.startsWith(spaceDir.canonicalFile.path + File.separator)
    if (!inside) throw SiblingProotRefusal("'$path' resolves outside the Space")
    return host
  }

  /** `.`/`..` resolved lexically, `..` at the root clamping there - an in-root path cannot climb out of its root. */
  private fun normalizeInRoot(path: String): String {
    val out = ArrayDeque<String>()
    val segments = path.split("/")
    segments.forEach { seg ->
      if (seg == "..") {
        out.removeLastOrNull()
        return@forEach
      }
      if (seg.isEmpty() || seg == ".") return@forEach
      out.addLast(seg)
    }
    return "/" + out.joinToString("/")
  }

  /** `-p`'s need is known, and it is the one refusal with a message of its own. */
  private val PORT_FORWARD_FLAGS = setOf("-p", "--port-forward")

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

  /** Every option name and the rule that governs it; declared after the sets it reads, which is when they exist. */
  private val OPTION_ROLES: Map<String, OptionRole> = ROOTFS_FLAGS.associateWith { OptionRole.ROOTFS } +
    BIND_FLAGS.associateWith { OptionRole.BIND } +
    PASSTHROUGH.associateWith { OptionRole.PASSTHROUGH }
}
