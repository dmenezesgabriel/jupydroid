package com.jupydroid.app.data.space

import java.io.File

/**
 * Writes one Space pip config from the app's template, and upgrades the app's earlier default.
 *
 * `compile = false` leaves bytecode to CPython on first import: pip compiles every module a wheel
 * ships, sequentially under proot, which is most of a large install's wait; Python then compiles
 * only what is imported, and the cache lands beside the module as usual. Hashes, the user base,
 * console scripts, a venv's own pip and `--compile` keep their behaviour (ADR-0011).
 *
 * Once a person edits the file it is theirs: only a missing file or the exact earlier template is
 * written.
 */
internal object PipConfigFile {
  private const val LEGACY_TEMPLATE = "[install]\nuser = true\n"
  private const val TEMPLATE = "[install]\nuser = true\ncompile = false\n"

  /** Writes [relativePath] under [spaceDir] unless it holds content other than the app's templates. */
  fun ensure(spaceDir: File, relativePath: String) {
    val pipConf = File(spaceDir, relativePath)
    if (!pipConf.exists()) {
      write(pipConf, TEMPLATE)
      return
    }
    if (pipConf.readText() == LEGACY_TEMPLATE) write(pipConf, TEMPLATE)
  }

  private fun write(pipConf: File, text: String) {
    val parent = pipConf.parentFile
    parent?.mkdirs()
    pipConf.writeText(text)
  }
}
