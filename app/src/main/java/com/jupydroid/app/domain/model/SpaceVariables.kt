package com.jupydroid.app.domain.model

/**
 * Every name the app sets on a Space's processes, which a person's own variables may not.
 *
 * Each one is what makes a Space's disk and its processes agree - a `HOME` or `TMPDIR` the
 * directory never had, a `PATH` that misses `pkgs/bin`, a `LD_PRELOAD` without the SIGSYS
 * handler - so none is the person's to override (ADR-0072). Every reference lets a user value win
 * (`winlator@fb66541 GuestProgramLauncherComponent.java` `putAll`s its bag over the derived
 * set); this is the deliberate deviation.
 *
 * A name that only some rootfs builds set - the preloads, the nameservers - is locked whichever
 * rootfs this is. `SpaceRuntimeTest.derivedVariableNamesAreExactlyWhatEveryProcessIsGiven` holds
 * this set equal to what `SpaceRuntime` actually sets, so adding a variable there without adding it
 * here fails a test.
 */
val DERIVED_VARIABLE_NAMES: Set<String> = setOf(
  "PYTHONFAULTHANDLER",
  "HOME",
  "TMPDIR",
  "JUPYTER_RUNTIME_DIR",
  "SHELL",
  "ENV",
  "PYTHONUSERBASE",
  "PIP_ONLY_BINARY",
  "PIP_BREAK_SYSTEM_PACKAGES",
  "PATH",
  "LD_PRELOAD",
  "JUPYDROID_SIGSYS_LOG",
  "JUPYDROID_NAMESERVERS",
  // The `jupydroid-proot` shim's channel to the app's spawn service; derived from the
  // Space's own directory name, so it is not a variable a person may set either.
  "JUPYDROID_SPACE_ID",
  // The kernelspec a new notebook starts, which `jupydroid-env pip` installs for: a person-set
  // value would point the terminal's install at a kernel their notebooks never run.
  "JUPYDROID_DEFAULT_KERNEL",
  // Whether that kernel's interpreter is the gnu payload's; the terminal's bare-pip notice reads
  // it, and a person-set value could make the notice lie.
  "JUPYDROID_DEFAULT_KERNEL_IS_GNU",
  // Points every proot-distro call - `docker` and the `pd` escape hatch alike - at the app's
  // shim; a user-set `proot` here would nest under the Space's own proot and fail.
  "PD_PROOT_BIN",
  "PROOT_LOADER",
  "PROOT_TMP_DIR",
  // Where `--link2symlink` keeps the file behind each faked hard link: the Space's own
  // directory, which a person-set value would point outside the rootfs and leave every
  // member dangling (`tools/proot/patches/link2symlink-l2s-dir.patch`).
  "PROOT_L2S_DIR",
  // Set on the glibc kernel alone through its kernelspec env (ADR-0166): a Space-wide value
  // would answer every musl process's seccomp traps with ENOSYS and cost it the SIGSYS log.
  "PROOT_SIGSYS_ENOSYS",
)

/**
 * The names [SpaceSettings.threadCap] is written as, which a person's own variables may not set
 * around it. Both OpenBLAS builds in the shipped rootfs read them
 * (`usr/lib/python3.12/site-packages/numpy.libs/libscipy_openblas64_-*.so`,
 * `scipy.libs/libscipy_openblas-*.so`), `OPENBLAS_NUM_THREADS` first; `OMP_NUM_THREADS` is the
 * one any OpenMP library reads too.
 */
val THREAD_CAP_VARIABLE_NAMES: List<String> = listOf("OPENBLAS_NUM_THREADS", "OMP_NUM_THREADS")

/**
 * Everything a Space's settings put in its processes' environment: the person's own variables,
 * and the thread cap as each of [THREAD_CAP_VARIABLE_NAMES]. `SpaceRuntime` lays it under the
 * derived set.
 *
 * ```
 * SpaceSettings(threadCap = 1).spaceProcessVariables()   // OPENBLAS_NUM_THREADS=1, OMP_NUM_THREADS=1
 * ```
 */
fun SpaceSettings.spaceProcessVariables(): Map<String, String> {
  val cap = threadCap ?: return environmentVariables
  return environmentVariables + THREAD_CAP_VARIABLE_NAMES.associateWith { cap.toString() }
}

/** What a variable's name must look like: the portable shell name (POSIX.1-2017 §3.235). */
const val VARIABLE_NAME_SHAPE: String = "[A-Za-z_][A-Za-z0-9_]*"

private val VARIABLE_NAME = Regex(VARIABLE_NAME_SHAPE)

/**
 * Why [name] cannot be one of a Space's own variables, or null when it can.
 *
 * One rule for the port and the Settings dialog, so a name the dialog lets through is never one
 * the port refuses - [IDLE_SHUTDOWN_MINUTES_RANGE]'s arrangement, for the other field.
 *
 * ```
 * variableNameRefusal("HOME")       // "'HOME' is derived from the Space's directory and cannot be set"
 * variableNameRefusal("OMP_NUM_THREADS")   // "'OMP_NUM_THREADS' is set by the Space's thread cap ..."
 * variableNameRefusal("GREETING")   // null
 * ```
 */
fun variableNameRefusal(name: String): String? =
  "'$name' is derived from the Space's directory and cannot be set".takeIf { name in DERIVED_VARIABLE_NAMES }
    ?: "'$name' is set by the Space's thread cap and cannot be set".takeIf { name in THREAD_CAP_VARIABLE_NAMES }
    ?: "variable name '$name'; expected $VARIABLE_NAME_SHAPE".takeIf { !VARIABLE_NAME.matches(name) }

/**
 * Why [value] cannot be the value of [name], or null when it can. A NUL ends a C string, so no
 * process environment can carry one - `ProcessBuilder` throws on it at start.
 */
fun variableValueRefusal(name: String, value: String): String? =
  "value of '$name' holds a NUL character; expected text without one".takeIf { '\u0000' in value }
