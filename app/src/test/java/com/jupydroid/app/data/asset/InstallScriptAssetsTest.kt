package com.jupydroid.app.data.asset

import com.jupydroid.app.domain.model.CHAT_HARNESS_CATALOG
import com.jupydroid.app.domain.model.CatalogEntry
import com.jupydroid.app.domain.model.TERMINAL_SHELL_CATALOG
import com.jupydroid.app.domain.model.TERMINAL_TOOL_CATALOG
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

private val CATALOG_ENTRIES: List<CatalogEntry> =
  CHAT_HARNESS_CATALOG + TERMINAL_SHELL_CATALOG + TERMINAL_TOOL_CATALOG

/**
 * The shipped tree owes the catalog: every installable entry's `<id>.sh` sits in
 * `src/main/assets/install-scripts/`, bundled into the APK by `mergeDebugAssets`. The port's own
 * tests fake the read (`InMemoryAssets`), so only the real directory proves the pairing - a
 * catalog entry with no asset beside it fails at tap-time on a device, nowhere earlier.
 * Unit tests run with the module as the working directory, the same read `ArchitectureGuardTest`
 * (`app/src/test/java/com/jupydroid/app/architecture/ArchitectureGuardTest.kt`) makes of
 * `src/main/java`.
 */
class InstallScriptAssetsTest {
  private fun scriptOf(entry: CatalogEntry) = File(ASSET_DIR, "${entry.id}.sh")

  /** `installable` is the contract's promise that the row can expand a script - the file must be there. */
  @Test
  fun everyInstallableEntryShipsItsScript() {
    CATALOG_ENTRIES.filter { it.installable }.forEach { entry ->
      assertTrue("${entry.id}: ${scriptOf(entry)} is not in the tree", scriptOf(entry).isFile)
    }
  }

  /** What the section's expander shows and `SpaceShell` runs: a sh script that names what it installs. */
  @Test
  fun eachShippedScriptIsAShellScriptNamingItsExecutable() {
    CATALOG_ENTRIES.filter { it.installable }.forEach { entry ->
      val script = scriptOf(entry).readText()

      assertTrue("${entry.id}: $script", script.startsWith("#!/bin/sh"))
      assertTrue("${entry.id}: $script", entry.executable in script)
    }
  }

  /** The image's own entries list and probe but never offer an install, so no script ships for one. */
  @Test
  fun aNonInstallableEntryShipsNoScript() {
    CATALOG_ENTRIES.filterNot { it.installable }.forEach { entry ->
      assertFalse("${entry.id}: ${scriptOf(entry)} ships for a non-installable entry", scriptOf(entry).exists())
    }
  }

  private companion object {
    val ASSET_DIR = File("src/main/assets/install-scripts")
  }
}
