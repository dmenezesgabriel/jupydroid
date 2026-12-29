package com.jupydroid.app.data.space

import java.io.File

/**
 * Makes the gnu payload's own pip install into the kernel's user base, and leaves a venv's pip
 * alone - the same argument [SpacePipConfig] makes for the musl side.
 *
 * pip's SITE config file is `<sys.prefix>/pip.conf` (`pip/_internal/configuration.py`, pip
 * 26.3 in the pinned payload), and the payload's interpreter has `sys.prefix` `/opt/gnu/python`,
 * so `opt/gnu/python/pip.conf` is read by the kernel's `%pip` only: `user = true` grounds
 * installs in `PYTHONUSERBASE` (`/pkgs-gnu`, [SpaceKernelSpec.DEFAULT_KERNEL_ENV]) unflagged.
 * The payload is shared read-only across Spaces (ADR-0166), so the Space's own file lives under
 * `.jupydroid/gnu-pip.conf` and proot binds it over `/opt/gnu/python/pip.conf`. The musl image's
 * `usr/pip.conf` is never read here - a different prefix - and a venv's pip reads its own
 * prefix's, so the two user bases cannot contaminate each other (ADR-0166).
 *
 * Written only when missing or still the app's earlier template: once the person edits it, it is
 * the Space's own file (ADR-0073). A Space from before the shared store has its
 * `opt/gnu/python/pip.conf` moved here first.
 *
 * ```
 * GnuPipConfig.ensure(spaceDirIn(spacesDir(context), space.id))
 * ```
 */
object GnuPipConfig {
  /** The Space's own copy, inside its state so a base image replacement keeps it. */
  const val PIP_CONF_PATH = ".jupydroid/gnu-pip.conf"

  /** Where the pip.conf of a Space from before the shared payload lives. */
  private const val LEGACY_PIP_CONF_PATH = "opt/gnu/python/pip.conf"

  /** Where proot binds [PIP_CONF_PATH] inside the guest. */
  const val GUEST_PIP_CONF_PATH = "/opt/gnu/python/pip.conf"

  /**
   * Writes [PIP_CONF_PATH] under [spaceDir] from the app's template after rescuing a legacy file,
   * upgrading the earlier default that lacked `compile = false`, and leaving any edited file alone.
   */
  fun ensure(spaceDir: File) {
    rescueLegacy(spaceDir)
    PipConfigFile.ensure(spaceDir, PIP_CONF_PATH)
  }

  private fun rescueLegacy(spaceDir: File) {
    val pipConf = File(spaceDir, PIP_CONF_PATH)
    val legacy = File(spaceDir, LEGACY_PIP_CONF_PATH)
    if (pipConf.exists() || !legacy.isFile) return
    pipConf.parentFile?.mkdirs()
    pipConf.writeText(legacy.readText())
  }
}
