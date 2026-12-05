package com.jupydroid.app.data.space

import java.io.File

/**
 * proot-distro arrives by pip, not by the rootfs: it ships under the Space's own
 * `PYTHONUSERBASE` the way a user's `pip install` would land it, so it can also update and
 * it never bloats the image (`tools/rootfs/requirements.lock` is the image's manifest).
 *
 * Whether it is already there is pip's own verdict - the `proot_distro` package under the
 * interpreter-versioned site-packages of [SpaceDirs.pkgs] - not a marker of ours: an
 * install the user ran, restored, or copied counts, and a half-written marker never would.
 * The `==5.10.3` pin names the version `docker_pd.py` was measured against, since the
 * front calls pd internals (`app/src/main/assets/space-tools/docker_pd.py` has the same
 * spec).
 *
 * A failed install is logged, never thrown: an offline first start must still bring the
 * Space up - `docker` reports the same install's retry where it would matter.
 *
 * ```
 * ProotDistroInstall.ensureInstalled(spaceDir, run = { boundedSpaceScript(runtime, it) }, log)
 * ```
 */
object ProotDistroInstall {
  private const val PIP_SCRIPT = "python3 -m pip install --no-input 'proot-distro==5.10.3'"

  /** The failure log's share of pip's output - the tail is where pip puts the reason. */
  private const val LOG_OUTPUT_TAIL = 400

  /** pip-installs proot-distro into [spaceDir]'s user base unless a `proot_distro` package is there. */
  suspend fun ensureInstalled(
    spaceDir: File,
    run: suspend (String) -> ProcessOutcome,
    log: SpaceLifecycleLog = SpaceLifecycleLog.Silent,
  ) {
    if (packagePresent(spaceDir)) return
    val outcome = run(PIP_SCRIPT)
    if (!outcome.succeeded) {
      log.reached(
        "proot-distro install failed",
        mapOf("exitCode" to outcome.exitCode.toString(), "output" to outcome.output.takeLast(LOG_OUTPUT_TAIL)),
      )
    }
  }

  /** pip's check, done by hand: `site-packages/proot_distro` under any `pkgs/lib/python*` dir. */
  private fun packagePresent(spaceDir: File): Boolean {
    val lib = File(spaceDir, "$SPACE_PKGS_DIR/lib").listFiles() ?: return false
    return lib.any { it.name.startsWith("python") && File(it, "site-packages/proot_distro").isDirectory }
  }
}
