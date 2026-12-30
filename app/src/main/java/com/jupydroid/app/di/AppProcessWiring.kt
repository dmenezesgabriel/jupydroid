package com.jupydroid.app.di

import com.jupydroid.app.domain.model.ActiveTerminals
import com.jupydroid.app.domain.model.spaceWithId
import com.jupydroid.extension.api.Extension
import com.jupydroid.extensions.ai.AiExtension
import com.jupydroid.extensions.git.GitExtension

/**
 * The process-lifetime wiring that is not a port: the per-Space factory, the built-in extensions
 * and the startup pre-read.
 */
data class AppProcessWiring(
  /**
   * Builds the ports of the Space named by its first argument - called once per Space, through
   * [AppContainer.portsOf] - and hands its terminals the app's one count of open shells, the
   * second. Its default hands every Space the fakes, which is what a test that never enters one
   * needs.
   */
  val enteredSpacePorts: (String, ActiveTerminals) -> EnteredSpacePorts = { spaceId, terminals ->
    EnteredSpacePorts(
      execution = EnteredExecutionPorts(space = spaceWithId(spaceId), activeTerminals = terminals),
    )
  },
  /**
   * Every extension built into the APK (ADR-0104) - the one place one is constructed. The real
   * extension rather than a fake by default, because an extension already falls back on its own
   * fakes where the Space has no server (`SidePanelHost.server`).
   */
  val extensions: List<Extension> = listOf(GitExtension(), AiExtension()),
  /**
   * Reads each installed Space's server import into the page cache, once, as the process starts
   * (ADR-0081) - so it is launched here, where the container is built once per process. Its
   * default reads nothing, which is what a device with no runnable Space and every test get.
   */
  val preReadServerImports: suspend () -> Unit = {},
)
