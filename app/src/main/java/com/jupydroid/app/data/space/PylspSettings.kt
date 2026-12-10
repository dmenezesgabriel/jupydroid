package com.jupydroid.app.data.space

import com.jupydroid.app.data.disk.kernelDirsOf
import com.jupydroid.app.data.disk.kernelInterpreterOf
import com.jupydroid.app.data.disk.kernelJsonIn
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

/**
 * What `workspace/didChangeConfiguration` tells a Space's `pylsp` about the notebook it serves,
 * read off the same `kernel.json` its server starts the kernel from.
 *
 * Two things are not the server's to guess:
 *
 *  - **`E402` is not a notebook rule.** The document is every code cell joined into one module
 *    ([com.jupydroid.app.ui.editor.NotebookVirtualDocument]), so a statement in an earlier cell is
 *    an "import boundary" and every later cell's imports were flagged "not at top of file" - a
 *    false positive by construction, not a style finding about the notebook.
 *  - **jedi must resolve against the kernel's interpreter.** `pylsp` runs on the Space's musl
 *    `python3`, while a notebook's kernel is the gnu payload or a project venv (ADR-0166); left
 *    alone, jedi answers completions and definitions from a user base the kernel never sees.
 *    `jedi.environment` is the interpreter and `jedi.env_vars` is the environment the spec starts
 *    it under - which is where the glibc half lives (`LD_PRELOAD`, `PROOT_SIGSYS_ENOSYS`,
 *    `PYTHONUSERBASE=/pkgs-gnu`), so jedi's own probe subprocess starts the way the kernel does.
 *
 * ```
 * pylspSettings(SpaceDirs(spaceDir), "python3", runtime.environment())   // {"pylsp":{"plugins":{…}}}
 * ```
 *
 * @param spaceEnvironment what [SpaceRuntime.environment] gives every Space process; a spec's own
 *   `env` is layered over it, the same merge `jupyter_client` makes for the kernel.
 * @return the `settings` object the notification carries; the `jedi` block is absent when [kernel]
 *   names no spec on this Space's disk or its spec names no interpreter.
 */
internal fun pylspSettings(dirs: SpaceDirs, kernel: String?, spaceEnvironment: Map<String, String>): JsonObject =
  buildJsonObject {
    put("pylsp", pylspPlugins(dirs, kernel, spaceEnvironment))
  }

/** The `pylsp` block: its plugin map, under the key the server reads. */
private fun pylspPlugins(dirs: SpaceDirs, kernel: String?, spaceEnvironment: Map<String, String>): JsonObject =
  buildJsonObject {
    put("plugins", pluginMap(dirs, kernel, spaceEnvironment))
  }

/** The plugin map every server gets: the notebook rule, and the kernel's interpreter when known. */
private fun pluginMap(dirs: SpaceDirs, kernel: String?, spaceEnvironment: Map<String, String>): JsonObject =
  buildJsonObject {
    put("pycodestyle", pycodestylePlugins())
    val jedi = jediBlock(dirs, kernel, spaceEnvironment)
    if (jedi != null) put("jedi", jedi)
  }

/** pycodestyle's one notebook rule: an import after an earlier cell's statement is not E402. */
private fun pycodestylePlugins(): JsonObject = buildJsonObject {
  putJsonArray("ignore") { add("E402") }
}

/** One kernel spec's interpreter and the environment it starts under. */
private class KernelEnvironment(val interpreter: String, val variables: Map<String, String>)

/** The `jedi` block for [kernel]'s spec, or null when there is no interpreter to point it at. */
private fun jediBlock(dirs: SpaceDirs, kernel: String?, spaceEnvironment: Map<String, String>): JsonObject? {
  val environment = kernelEnvironmentOf(dirs, kernel, spaceEnvironment)
  return environment?.let(::jediJson)
}

private fun jediJson(environment: KernelEnvironment): JsonObject = buildJsonObject {
  put("environment", environment.interpreter)
  put("env_vars", variablesJson(environment.variables))
}

private fun variablesJson(variables: Map<String, String>): JsonObject = buildJsonObject {
  variables.forEach { (name, value) -> put(name, value) }
}

private fun kernelEnvironmentOf(
  dirs: SpaceDirs,
  kernel: String?,
  spaceEnvironment: Map<String, String>,
): KernelEnvironment? = specOf(dirs, kernel)?.let { spec ->
  kernelInterpreterOf(spec)?.let { interpreter ->
    KernelEnvironment(interpreter, spaceEnvironment + environmentOf(spec))
  }
}

/** [kernel]'s `kernel.json` on this Space's disk, or null when no directory holds it. */
private fun specOf(dirs: SpaceDirs, kernel: String?): JsonObject? {
  val name = kernel?.lowercase()
  val directories = kernelDirsOf(dirs)
  val match = directories.firstOrNull { (specName, _) -> specName == name }
  val directory = match?.second
  return directory?.let(::kernelJsonIn)
}

/** A spec's `env` object as strings - empty where the value is not an object or an entry not text. */
private fun environmentOf(spec: JsonObject): Map<String, String> {
  val env = spec["env"] as? JsonObject ?: return emptyMap()
  val entries = env.entries
  val pairs = entries.mapNotNull { (name, entry) -> textOf(entry)?.let { value -> name to value } }
  return pairs.toMap()
}

/** A spec env value's text, or null when it is not a JSON primitive. */
private fun textOf(element: JsonElement): String? = (element as? JsonPrimitive)?.content
