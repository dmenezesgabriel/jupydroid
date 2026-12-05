package com.jupydroid.app.data.asset

import com.jupydroid.app.domain.model.CatalogEntry
import com.jupydroid.app.domain.port.InstallScripts
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.io.InputStream

/** The directory inside the APK's assets holding one `<entry id>.sh` per installable catalog entry. */
private const val INSTALL_SCRIPTS_ASSET_DIR = "install-scripts"

/**
 * The install scripts shipped in the APK's assets, so the text the Settings section shows is the
 * text that was in the tree the APK was built from - and the same string `SpaceShell` runs.
 *
 * [openAsset] is `AssetManager.open`, injected so the read is testable without a device.
 *
 * ```
 * AssetInstallScripts(context.assets::open)
 * ```
 */
class AssetInstallScripts(
  private val openAsset: (String) -> InputStream,
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) : InstallScripts {
  override suspend fun installScript(entry: CatalogEntry): String = withContext(ioDispatcher) {
    readScript("$INSTALL_SCRIPTS_ASSET_DIR/${entry.id}.sh")
  }

  /** The script's text; a missing asset refuses with the path a maintainer needs to find it. */
  private fun readScript(path: String): String = try {
    openAsset(path).use { it.readBytes().toString(Charsets.UTF_8) }
  } catch (failure: IOException) {
    throw IllegalStateException(
      "install script asset '$path' is not in the APK; an installable catalog entry ships its script beside it",
      failure,
    )
  }
}
