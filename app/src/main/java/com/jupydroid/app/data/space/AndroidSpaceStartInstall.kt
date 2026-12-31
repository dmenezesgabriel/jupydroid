package com.jupydroid.app.data.space

import android.content.Context
import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.model.spaceWithId
import kotlinx.coroutines.CoroutineScope
import java.io.File

/**
 * What the Space [id]'s start installs before its server: base's versioned image
 * ([BaseSpaceInstaller]), or, for any other Space, the image only where its rootfs is missing -
 * which is how a restore leaves it ([SpaceImageInstaller.extractIfAbsent]) - and then the gnu
 * interpreter payload ([SpaceGnuImageInstaller.ensureInstalled]), which every Space gains
 * additively: an existing one keeps its image and gets the second interpreter over it
 * (ADR-0166). The kernelspec, the kernel provisioner, the gnu pip.conf, the `jupydroid-env` helper
 * and the gnu console-script bridge are rewritten on every start, not only at extract: a Space
 * whose image predates the glibc kernel still gets today's spec, and one whose APK update carried
 * a newer helper script gets it too. The `jupydroid-proot` shim and the `docker` front ride the
 * same rewrite, and proot-distro itself arrives by pip - fs-guarded, so a Space that has it pays
 * nothing, and log-not-fail so an offline start still opens the Space
 * ([ProotDistroInstall.ensureInstalled]). A non-base Space's writable dirs are provisioned
 * here too: nothing else has run them yet, and the pip install's proot binds fail without
 * `tmp`/`dev-shm`.
 *
 * The packages a rootfs bump recorded are re-added on [restoreScope], never awaited here: a
 * network that hangs to the bound must cost the start nothing (ADR-0231). A caller that is not a
 * server start - a Settings script's prepare - passes null, so a restore never races the `apk`
 * command that prepare is about to run.
 *
 * ```
 * SpaceServer(SpaceServerSetup(space, installOnStartOf(context, space.id, applicationScope), …))
 * ```
 */
internal fun installOnStartOf(context: Context, id: String, restoreScope: CoroutineScope? = null): suspend () -> Unit {
  val spaceDir = spaceDirIn(spacesDir(context), id)
  return {
    installImage(context, id, spaceDir)
    gnuSpaceImageInstaller(context).ensureInstalled(spaceDir)
    GnuPipConfig.ensure(spaceDir)
    SpaceKernelSpec.install(spaceDir)
    JupydroidKernelProvisioner.install(spaceDir, openAsset = context.assets::open)
    JupydroidEnvHelper.install(spaceDir, openAsset = { context.assets.open(it) })
    JupydroidProjectEnv.install(spaceDir, openAsset = { context.assets.open(it) })
    JupydroidProotShim.install(spaceDir, openAsset = { context.assets.open(it) })
    JupydroidDockerFront.install(spaceDir, openAsset = { context.assets.open(it) })
    SpaceDirs(spaceDir).ensure()
    ensureProotDistro(context, id, spaceDir)
    GnuConsoleScriptBridge(SpaceDirs(spaceDir)).sync()
    restoreRecordedPackages(context, id, spaceDir, restoreScope)
  }
}

/**
 * The apk restore of a rootfs bump, off the start's path, through the same bounded shell as pip.
 * Its proot and guest scratch live in their own directory, not the Space's `tmp`: the server start
 * this runs beside clears `tmp` and must not meet a `proot-<pid>-*` directory this restore is
 * still using.
 */
private fun restoreRecordedPackages(context: Context, id: String, spaceDir: File, restoreScope: CoroutineScope?) {
  if (restoreScope == null) return
  ApkWorldRestore().restorePendingInBackground(
    scope = restoreScope,
    spaceDir = spaceDir,
    run = { script ->
      val request = BoundedShellRequest(
        arg0 = "apk-restore",
        script = script,
        timeout = STARTUP_SCRIPT_TIMEOUT,
        extraEnv = apkRestoreEnvironment(spaceDir),
      )
      boundedShellOutcome(spaceRuntime(context, spaceWithId(id)), request)
    },
    log = LogcatSpaceLifecycleLog,
  )
}

internal const val APK_RESTORE_SCRATCH_DIR = ".jupydroid/apk-restore-tmp"

internal fun apkRestoreEnvironment(spaceDir: File): Map<String, String> {
  val scratch = File(spaceDir, APK_RESTORE_SCRATCH_DIR)
  check(scratch.isDirectory || scratch.mkdirs()) {
    "could not create '$scratch': expected a directory for the apk restore scratch"
  }
  return mapOf(
    "PROOT_TMP_DIR" to scratch.path,
    "TMPDIR" to "/$APK_RESTORE_SCRATCH_DIR",
    "JUPYDROID_SIGSYS_LOG" to "/$APK_RESTORE_SCRATCH_DIR/sigsys.log",
  )
}

/** Base runs its versioned install; any other Space extracts the image only where a restore left none. */
private suspend fun installImage(context: Context, id: String, spaceDir: File) {
  if (id == BASE_SPACE.id) {
    baseSpaceInstaller(context).installIfNeeded()
    return
  }
  spaceImageInstaller(context).extractIfAbsent(spaceDir)
}

/**
 * proot-distro arrives by pip through the Space's own bounded shell - `SpaceDirs.ensure` has run
 * by here, because the pip install's proot binds fail without `tmp`/`dev-shm`.
 */
private suspend fun ensureProotDistro(context: Context, id: String, spaceDir: File) =
  ProotDistroInstall.ensureInstalled(
    spaceDir,
    run = {
      val request = BoundedShellRequest("proot-distro-install", it, STARTUP_SCRIPT_TIMEOUT)
      boundedShellOutcome(spaceRuntime(context, spaceWithId(id)), request)
    },
    log = LogcatSpaceLifecycleLog,
  )
