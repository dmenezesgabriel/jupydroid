package com.jupydroid.app.data.asset

import com.jupydroid.app.domain.model.CHAT_HARNESS_CATALOG
import com.jupydroid.app.domain.port.InstallScripts
import com.jupydroid.app.domain.port.InstallScriptsContract
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

private val BUNDLED_SCRIPTS = mapOf(
  "install-scripts/opencode.sh" to "#!/bin/sh\necho installing opencode\n",
  "install-scripts/claude-agent-acp.sh" to "#!/bin/sh\necho installing claude-agent-acp\n",
  "install-scripts/zsh.sh" to "#!/bin/sh\necho installing zsh\n",
  "install-scripts/google-colab-cli.sh" to "#!/bin/sh\necho installing colab\n",
)

class AssetInstallScriptsTest : InstallScriptsContract() {
  private fun bundled(files: Map<String, String> = BUNDLED_SCRIPTS) =
    InMemoryAssets(files).let { AssetInstallScripts(it::open, Dispatchers.Unconfined) }

  override fun scripts(): InstallScripts = bundled()

  @Test
  fun readsTheScriptAssetNamedForTheEntry() = runTest {
    val assets = InMemoryAssets(BUNDLED_SCRIPTS)
    val scripts = AssetInstallScripts(assets::open, Dispatchers.Unconfined)
    val opencode = CHAT_HARNESS_CATALOG.first { it.id == "opencode" }

    scripts.installScript(opencode)

    assertEquals(listOf("install-scripts/opencode.sh"), assets.opened)
  }

  @Test
  fun returnsTheScriptByteForByte() = runTest {
    val claude = CHAT_HARNESS_CATALOG.first { it.id == "claude-agent-acp" }

    assertEquals(
      "#!/bin/sh\necho installing claude-agent-acp\n",
      bundled().installScript(claude),
    )
  }

  @Test
  fun aMissingScriptNamesItsPath() {
    val without = BUNDLED_SCRIPTS - "install-scripts/opencode.sh"
    val opencode = CHAT_HARNESS_CATALOG.first { it.id == "opencode" }

    val failure = assertThrows(IllegalStateException::class.java) {
      runBlocking { bundled(without).installScript(opencode) }
    }

    assertTrue(failure.message.orEmpty(), "install-scripts/opencode.sh" in failure.message.orEmpty())
  }
}
