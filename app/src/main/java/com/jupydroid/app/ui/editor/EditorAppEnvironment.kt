package com.jupydroid.app.ui.editor

import com.jupydroid.app.di.AppPlatformPorts
import com.jupydroid.app.di.AppRuntimePorts
import com.jupydroid.app.di.AppSettingsPorts
import com.jupydroid.app.domain.model.ActiveCellRuns
import com.jupydroid.app.domain.model.LanguageServerClients
import com.jupydroid.app.domain.model.NotebookBreakpoints
import com.jupydroid.app.domain.port.EditorSettingsRepository
import com.jupydroid.app.domain.port.LanguageServerPort
import com.jupydroid.app.domain.port.WheelIndex
import kotlinx.coroutines.CoroutineScope

/**
 * The app-lifetime collaborators an [EditorViewModel] reads, grouped by the owner values
 * `AppContainer` already holds: its runtime, settings and platform ports beside the application
 * scope, the shared run counter and the breakpoint registry.
 *
 * The defaults are the same fakes every other port defaults to, so a test that drives an editor
 * alone passes only the scope and the owners its case is about.
 */
class EditorAppEnvironment(
  val applicationScope: CoroutineScope,
  /** The app runtime ports: the Space's language server and its open-client count. */
  val runtime: AppRuntimePorts = AppRuntimePorts(),
  /** The app settings ports: the editor's autosave and view preferences. */
  val settings: AppSettingsPorts = AppSettingsPorts(),
  /** The platform ports: what PyPI publishes, so a `%pip` miss is explained from its source. */
  val platform: AppPlatformPorts = AppPlatformPorts(),
  /**
   * Only written to, and only by `NotebookKernel`: it is the app's count of runs in flight, and what
   * the idle backstop reads before it stops the server under a backgrounded computation.
   */
  val activeCellRuns: ActiveCellRuns = ActiveCellRuns(),
  /**
   * Where a breakpoint outlives the ViewModel - see [NotebookBreakpoints]'s own doc for why the
   * debugger cannot hold that state itself.
   */
  val notebookBreakpoints: NotebookBreakpoints = NotebookBreakpoints(),
) {
  val editorSettings: EditorSettingsRepository get() = settings.editorSettings
  val languageServer: LanguageServerPort get() = runtime.languageServer
  val languageServerClients: LanguageServerClients get() = runtime.languageServerClients
  val wheelIndex: WheelIndex get() = platform.wheelIndex
}
