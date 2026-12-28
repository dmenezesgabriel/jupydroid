package com.jupydroid.app.data.space

import java.io.File

/**
 * Makes the gnu payload's own pip install into the kernel's user base, and leaves a venv's pip
 * alone - the same argument [SpacePipConfig] makes for the musl side.
 *
 * pip's SITE config file is `<sys.prefix>/pip.conf` (`pip/_internal/configuration.py` in the
 * pinned rootfs), and the payload's interpreter has `sys.prefix` `/opt/gnu/python`, so
 * `opt/gnu/python/pip.conf` is read by the kernel's `%pip` only: `user = true` grounds installs
 * in `PYTHONUSERBASE` (`/pkgs-gnu`, [SpaceKernelSpec.DEFAULT_KERNEL_ENV]) unflagged. The musl
 * image's `usr/pip.conf` is never read here - a different prefix - and a venv's pip reads its
 * own prefix's, so the two user bases cannot contaminate each other (ADR-0166).
 *
 * Written only when missing or still the app's earlier template: once the person edits it, it is
 * the Space's own file (ADR-0073).
 *
 * ```
 * GnuPipConfig.ensure(spaceDirIn(spacesDir, space.id))
 * ```
 */
object GnuPipConfig {
  private const val PIP_CONF_PATH = "opt/gnu/python/pip.conf"

  /**
   * Writes `opt/gnu/python/pip.conf` under [spaceDir] from the app's template, upgrading the
   * earlier default that lacked `compile = false`, and leaving any edited file alone.
   */
  fun ensure(spaceDir: File) {
    PipConfigFile.ensure(spaceDir, PIP_CONF_PATH)
  }
}
