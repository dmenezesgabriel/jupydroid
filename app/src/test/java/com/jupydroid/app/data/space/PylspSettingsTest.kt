package com.jupydroid.app.data.space

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * The settings a `pylsp` is handed for a notebook: the notebook rules that are not the server's to
 * guess, and the interpreter its jedi must resolve against, read off the same `kernel.json` the
 * kernel starts from.
 */
class PylspSettingsTest {
  @get:Rule val tempFolder = TemporaryFolder()

  private val spaceDir: File get() = tempFolder.root
  private val spaceEnvironment = mapOf("HOME" to "/home/jupydroid", "PYTHONUSERBASE" to "/pkgs")

  @Test
  fun settings_ignoreE402_becauseACellBoundaryIsNotAnImportBoundary() {
    val settings = pylspSettings(SpaceDirs(spaceDir), kernel = null, spaceEnvironment)

    assertEquals(JsonArray(listOf(JsonPrimitive("E402"))), ignoredCodes(settings))
  }

  @Test
  fun settings_pointJediAtTheKernelsInterpreter_andAtTheEnvItsSpecStarts() {
    writeSpec(
      "venv",
      argv = listOf("/home/jupydroid/p/.venv/bin/python", "-c", "runpy.run_path('/x.py')"),
      env = mapOf("PROOT_SIGSYS_ENOSYS" to "1", "PYTHONUSERBASE" to "/pkgs-gnu", "LD_PRELOAD" to ""),
    )

    val jedi = requireNotNull(jediBlockOf(pylspSettings(SpaceDirs(spaceDir), "venv", spaceEnvironment)))

    val interpreter = jedi["environment"]
    assertEquals("/home/jupydroid/p/.venv/bin/python", textOf(interpreter))
    val env = jedi.getValue("env_vars") as JsonObject
    assertEquals("1", textOf(env["PROOT_SIGSYS_ENOSYS"]))
    // The spec's own value wins over the Space's default: the glibc kernel installs into /pkgs-gnu.
    assertEquals("/pkgs-gnu", textOf(env["PYTHONUSERBASE"]))
    assertEquals("/home/jupydroid", textOf(env["HOME"]))
  }

  @Test
  fun settings_leaveJediAlone_whenNoSpecOnDiskNamesTheKernel() {
    assertNull(jediBlockOf(pylspSettings(SpaceDirs(spaceDir), "deleted-env", spaceEnvironment)))
    assertNull(jediBlockOf(pylspSettings(SpaceDirs(spaceDir), kernel = null, spaceEnvironment)))
  }

  @Test
  fun settings_leaveJediAlone_whenTheSpecNamesNoInterpreter() {
    writeSpec("broken", argv = emptyList(), env = emptyMap())

    assertNull(jediBlockOf(pylspSettings(SpaceDirs(spaceDir), "broken", spaceEnvironment)))
  }

  /** The notebook rules do not need a kernel: a spec-less Space still gets `E402` off. */
  @Test
  fun settings_keepTheNotebookRules_withoutAKernel() {
    val plugins = pluginsOf(pylspSettings(SpaceDirs(spaceDir), kernel = null, spaceEnvironment))

    assertFalse("a jedi block needs an interpreter", "jedi" in plugins)
  }

  /** The plugins object of a settings payload, read once. */
  private fun pluginsOf(settings: JsonObject): JsonObject {
    val pylsp = settings.getValue("pylsp") as JsonObject
    return pylsp.getValue("plugins") as JsonObject
  }

  /** The `jedi` block, or null when the server was not told an interpreter. */
  private fun jediBlockOf(settings: JsonObject): JsonObject? {
    val plugins = pluginsOf(settings)
    return plugins["jedi"] as? JsonObject
  }

  /** The `E402` ignore list pycodestyle was told. */
  private fun ignoredCodes(settings: JsonObject): JsonElement? {
    val pylsp = pluginsOf(settings)
    val pycodestyle = pylsp.getValue("pycodestyle") as JsonObject
    return pycodestyle["ignore"]
  }

  /** A JSON value's text, or null when it is not a primitive. */
  private fun textOf(element: JsonElement?): String? = (element as? JsonPrimitive)?.content

  private fun writeSpec(name: String, argv: List<String>, env: Map<String, String>) {
    val directory = File(spaceDir, "usr/share/jupyter/kernels/$name")
    directory.mkdirs()
    val argvJson = argv.joinToString(",") { value -> "\"$value\"" }
    val entries = env.entries
    val envJson = entries.joinToString(",") { (key, value) -> "\"$key\":\"$value\"" }
    val json = """{"argv":[$argvJson],"display_name":"Python ($name)","language":"python","env":{$envJson}}"""
    File(directory, "kernel.json").writeText(json)
  }
}
