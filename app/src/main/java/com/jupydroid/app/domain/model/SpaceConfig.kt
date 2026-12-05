package com.jupydroid.app.domain.model

import kotlinx.serialization.json.JsonObject
import java.time.Instant

/** The Python the bundled rootfs ships, stated once - `usr/bin/python3.12` is the same fact. */
const val BUNDLED_PYTHON_VERSION: String = "3.12"

/** What a user-created Space's directory is called, and the only id shape [nextSpaceId] mints. */
const val SPACE_ID_PREFIX: String = "space-"

/**
 * A Space's own record - what was configured about it, as against what its rootfs advertises.
 *
 * The split from [Space] is deliberate: [Space] is the identity a kernel, a server and a language
 * server are keyed by, and [kernels] there is read off the rootfs. This is the part a person
 * chose, and it is what `files/spaces/<id>/config.json` holds.
 *
 * **[id] is the directory's own name and is not in the file.** It cannot be, or the scan and the
 * file would be two sources for one fact and could disagree - which is why Winlator derives
 * `maxContainerId` from `loadContainers`' scan rather than storing it, and why its own `loadData`
 * has no `case "id"` for the id it writes (`container/ContainerManager.java:44-64`,
 * `container/Container.java:288`, `:314-388`). `Notebook`/`NotebookFile` split the same way.
 *
 * @property name what a row shows; a rename writes this and never moves the directory, so a
 *   notebook path, a running kernel and a server root all survive it.
 * @property created when the Space was made - the one field nothing but [SpaceRepository] writes.
 * @property requestedPackages what was asked for by name, which is not what is installed: a later
 *   and removes these, and pip's own answer is the record of what landed.
 * @property settings what every process of the Space honours from its next start - edited from the
 *   home only while the Space is stopped, so nothing is ever applied to a running process.
 * @property extra anything a later version of the app puts in `config.json` that this one does not
 *   model, kept verbatim so writing cannot shred it. `Container.extraData` is the same nested
 *   object (`Container.java:370-373`, `:306`) - an explicit field rather than nbformat's
 *   whole-object retention, because `config.json` is ours and is not an open format.
 */
data class SpaceConfig(
  val id: String,
  val name: String,
  val created: Instant,
  val pythonVersion: String = BUNDLED_PYTHON_VERSION,
  val requestedPackages: List<String> = emptyList(),
  val settings: SpaceSettings = SpaceSettings(),
  val extra: JsonObject = JsonObject(emptyMap()),
)

/** Five minutes: the timers every Space's server ran on before a Space could choose its own. */
const val DEFAULT_IDLE_SHUTDOWN_MINUTES: Int = 5

/**
 * A day. The ceiling keeps a typo from meaning a year, and keeps the minutes times 60 well inside an
 * `Int` when they become the server's seconds.
 */
const val MAX_IDLE_SHUTDOWN_MINUTES: Int = 24 * 60

/** Every idle shutdown a Space may hold, `0` (never) included - the port's rule and the dialog's. */
val IDLE_SHUTDOWN_MINUTES_RANGE: IntRange = 0..MAX_IDLE_SHUTDOWN_MINUTES

/**
 * The most threads OpenBLAS can run: the numpy and scipy wheels' OpenBLAS is built with
 * `NUM_THREADS=64` (`MacPython/openblas-libs@2b6df42 tools/build_steps.sh`), and clamps any larger
 * request to it, so a higher cap would promise what no library honours.
 */
const val MAX_THREAD_CAP: Int = 64

/** Every thread cap a Space may hold - the port's rule and the dialog's. */
val THREAD_CAP_RANGE: IntRange = 1..MAX_THREAD_CAP

/**
 * What a person set about how one Space runs, kept apart from its identity in [SpaceConfig].
 *
 * One value rather than a parameter per field, so the port's `configure` takes whatever the
 * settings grow into without its signature changing.
 *
 * @property idleShutdownMinutes how long the Space's server and its kernels may sit idle before they
 *   stop themselves; `0` means never. It becomes both of `jupyter_server`'s own timers, which read
 *   `0` the same way (`usr/lib/python3.12/site-packages/jupyter_server/serverapp.py`,
 *   `shutdown_no_activity_timeout`; `services/kernels/kernelmanager.py`, `cull_idle_timeout`).
 * @property environmentVariables the person's own variables, in the order they were added, given to
 *   the Space's server - and so to its kernels and terminals, which inherit its environment - and to
 *   its `pylsp`. Layered *under* the derived set, and no name may be one of
 *   [DERIVED_VARIABLE_NAMES] or [THREAD_CAP_VARIABLE_NAMES].
 * @property threadCap how many threads the numeric libraries may each run, written as every name in
 *   [THREAD_CAP_VARIABLE_NAMES] ([spaceProcessVariables]); null leaves each library its own
 *   default, which on OpenBLAS is one thread per core.
 * @property startupScript shell run in the Space, with its environment and from its workspace, before
 *   its server on every start; blank runs nothing. A non-zero exit fails the start, the way a
 *   dev container's failed `postStartCommand` stops the ones after it
 *   (<https://containers.dev/implementors/json_reference/>).
 * @property defaultKernel the kernelspec a session gets when it asks for none, and so the one a new
 *   notebook records: the server's `MappingKernelManager.default_kernel_name`
 *   (`usr/lib/python3.12/site-packages/jupyter_client/multikernelmanager.py`), which
 *   `jupyter_server/services/kernelspecs/handlers.py` answers as `default`. Read through
 *   [effectiveDefaultKernel], so a spec deleted since falls back to `python3`.
 * @property terminalShell which of [TERMINAL_SHELL_CATALOG]'s shells a new terminal opens: the id a
 *   pick stores, resolved through [effectiveTerminalShell] at the next start so a shell deleted
 *   since falls back to `sh`. terminado's `shell_command` is its direct equivalent
 *   (`usr/lib/python3.12/site-packages/jupyter_server_terminals/app.py`), and the Space's `SHELL`
 *   answers the same way for `!` escapes in a cell.
 */
data class SpaceSettings(
  val idleShutdownMinutes: Int = DEFAULT_IDLE_SHUTDOWN_MINUTES,
  val environmentVariables: Map<String, String> = emptyMap(),
  val threadCap: Int? = null,
  val startupScript: String = "",
  val defaultKernel: String = DEFAULT_KERNEL_ID,
  val terminalShell: String = DEFAULT_TERMINAL_SHELL,
)

/**
 * Refuses settings no Space may hold, whatever asks - the fake and the disk adapter both call it,
 * so a caller that is refused by one is refused by the other.
 *
 * ```
 * requireValidSpaceSettings(SpaceSettings(idleShutdownMinutes = 2))
 * ```
 */
fun requireValidSpaceSettings(settings: SpaceSettings) {
  require(settings.idleShutdownMinutes in IDLE_SHUTDOWN_MINUTES_RANGE) {
    "idle shutdown of ${settings.idleShutdownMinutes} minutes; expected $IDLE_SHUTDOWN_MINUTES_RANGE, where 0 is never"
  }
  require(settings.threadCap == null || settings.threadCap in THREAD_CAP_RANGE) {
    "thread cap of ${settings.threadCap}; expected $THREAD_CAP_RANGE, or none for the libraries' default"
  }
  require(isKernelName(settings.defaultKernel)) {
    "default kernel '${settings.defaultKernel}'; expected a kernelspec name, letters, digits, '.', '_' or '-'"
  }
  require(settings.terminalShell in TERMINAL_SHELL_CATALOG.map { it.id }) {
    "terminal shell '${settings.terminalShell}'; expected one of the catalog's shells: " +
      TERMINAL_SHELL_CATALOG.joinToString { it.id }
  }
  settings.environmentVariables.forEach { (name, value) ->
    val refusal = variableNameRefusal(name) ?: variableValueRefusal(name, value)
    require(refusal == null) { refusal.orEmpty() }
  }
}

/**
 * The id the next created Space takes: one above the highest number on disk.
 *
 * Winlator's own rule, and the reason nothing is stored - `loadContainers` recomputes
 * `maxContainerId` from the directories it finds, so a gap is never filled and deleting the
 * highest hands its id back (`container/ContainerManager.java:44-64`, `:98`). Ids with no number,
 * `base` included, cannot move the counter.
 *
 * ```
 * repository.spaces().nextSpaceId()   // "space-3", over base + space-1 + space-2
 * ```
 */
fun List<SpaceConfig>.nextSpaceId(): String = SPACE_ID_PREFIX + ((mapNotNull { it.number }.maxOrNull() ?: 0) + 1)

/**
 * The order a list of Spaces is shown in: the base Space, then the numbered ones, then the rest.
 *
 * Numbered by their **number**, so `space-2` precedes `space-10` where sorting the ids as text
 * would not - the same natural-order rule [inWorkspaceOrder] applies to file names, for the same
 * reason. The base Space leads because it is the one every other Space shares a rootfs with.
 * Unnumbered directories sort last, **by id** - the name can change and the id cannot.
 *
 * ```
 * repository.spaces().inSpaceOrder()
 * ```
 */
fun List<SpaceConfig>.inSpaceOrder(): List<SpaceConfig> = sortedWith(
  compareBy<SpaceConfig> { it.id != BASE_SPACE.id }
    .thenBy { it.number == null }
    .thenBy { it.number ?: 0 }
    .thenBy { it.id },
)

/** The number in a `space-<n>` id, or null for `base` and anything else nobody here minted. */
private val SpaceConfig.number: Int?
  get() {
    if (!id.startsWith(SPACE_ID_PREFIX)) return null
    val rest = id.removePrefix(SPACE_ID_PREFIX)
    return rest.toIntOrNull()
  }

/**
 * The record a Space directory has when it carries no readable `config.json`.
 *
 * Every installed device is in exactly this state for `base`: the rootfs extraction made the
 * directory and no code has ever written a config beside it, so a missing file is the norm rather
 * than corruption - and [created] is the directory's own mtime, the only honest answer available.
 * The base Space is the one id whose name the app already ships, so it keeps it.
 *
 * ```
 * defaultSpaceConfig(BASE_SPACE.id, Instant.ofEpochMilli(dir.lastModified()))   // name "Base"
 * ```
 */
fun defaultSpaceConfig(id: String, created: Instant): SpaceConfig {
  val baseName = BASE_SPACE.name
  val name = baseName.takeIf { id == BASE_SPACE.id } ?: id
  return SpaceConfig(id = id, name = name, created = created)
}

/**
 * The Space [id] names, or a refusal saying what was asked for and what there was.
 *
 * One home so the fake and the disk adapter refuse identically - a caller that catches one has to
 * work against the other, which is what `SpaceRepositoryContract` holds them both to.
 *
 * ```
 * spaces().spaceWithId("space-1")
 * ```
 */
fun List<SpaceConfig>.spaceWithId(id: String): SpaceConfig = firstOrNull { it.id == id }
  ?: throw IllegalArgumentException("no Space with id '$id'; expected one of ${map { it.id }}")

/**
 * Refuses to delete the base Space, whatever asks.
 *
 * It holds the 268 MiB rootfs every other Space shares and every open document runs against, and
 * there is no undo. A screen can decline to draw the control; only this can stop a caller.
 *
 * ```
 * requireDeletableSpace("space-1")
 * ```
 */
fun requireDeletableSpace(id: String) {
  require(id != BASE_SPACE.id) {
    "cannot delete the bundled base Space '$id'; expected a user-created id like '${SPACE_ID_PREFIX}1'"
  }
}
