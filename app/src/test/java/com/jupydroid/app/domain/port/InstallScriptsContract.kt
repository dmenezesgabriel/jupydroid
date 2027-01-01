package com.jupydroid.app.domain.port

import com.jupydroid.app.domain.model.CHAT_HARNESS_CATALOG
import com.jupydroid.app.domain.model.CatalogEntry
import com.jupydroid.app.domain.model.TERMINAL_SHELL_CATALOG
import com.jupydroid.app.domain.model.TERMINAL_TOOL_CATALOG
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every catalog's installable entries - the rows a section can expand and run a script for. */
private val INSTALLABLE_ENTRIES: List<CatalogEntry> =
  (CHAT_HARNESS_CATALOG + TERMINAL_SHELL_CATALOG + TERMINAL_TOOL_CATALOG).filter { it.installable }

/**
 * What every [InstallScripts] must do, whoever implements it: every installable catalog entry
 * answers a script that is a shell script naming the executable it installs. The section shows
 * these bytes and `SpaceShell` runs them, so "it installs opencode" has to be visible in the text
 * itself - the self-check's `command -v` is what names it.
 */
abstract class InstallScriptsContract {
  protected abstract fun scripts(): InstallScripts

  @Test
  fun everyInstallableEntryHasAScript() = runTest {
    INSTALLABLE_ENTRIES.forEach { entry ->
      assertTrue("${entry.id} has no install script", scripts().installScript(entry).isNotBlank())
    }
  }

  @Test
  fun theScriptIsAShellScriptNamingItsExecutable() = runTest {
    INSTALLABLE_ENTRIES.forEach { entry ->
      val script = scripts().installScript(entry)

      assertTrue("${entry.id}: $script", script.startsWith("#!/bin/sh"))
      assertTrue("${entry.id}: $script", entry.executable in script)
    }
  }
}
