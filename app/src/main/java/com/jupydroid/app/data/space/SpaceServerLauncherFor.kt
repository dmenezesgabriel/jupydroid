package com.jupydroid.app.data.space

import android.content.Context
import com.jupydroid.app.domain.port.KernelSpecs
import com.jupydroid.app.domain.port.SpaceRepository
import java.io.File

/**
 * The server launcher one Space's entry builds: the stored settings and default kernelspec the
 * Space's repository holds, under [context]'s native library directory.
 */
internal fun spaceServerLauncherFor(
  context: Context,
  spaceRepository: SpaceRepository,
  kernelSpecsOnDisk: KernelSpecs,
  nativeLibraryDir: File,
): JupyterServerLauncher = spaceServerLauncher(
  context,
  settingsFor = { space -> spaceRepository.storedSettingsOf(space) },
  defaultKernelFor = { space ->
    val specs = kernelSpecsOnDisk.specs(space)
    specs.default
  },
  nativeLibraryDir = nativeLibraryDir,
)
