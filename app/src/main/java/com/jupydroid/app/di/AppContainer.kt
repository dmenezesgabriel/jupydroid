package com.jupydroid.app.di

import com.jupydroid.app.data.crash.ExitReasonRecorder
import com.jupydroid.app.data.space.IdleServerStopper
import com.jupydroid.app.domain.model.ActiveCellRuns
import com.jupydroid.app.domain.model.ActiveTerminals
import com.jupydroid.app.domain.model.DeletedDocumentSessions
import com.jupydroid.app.domain.model.LanguageServerClients
import com.jupydroid.app.domain.model.NotebookBreakpoints
import com.jupydroid.app.domain.port.AppIconRepository
import com.jupydroid.app.domain.port.EditorSettingsRepository
import com.jupydroid.app.domain.port.ErrorLog
import com.jupydroid.app.domain.port.ErrorLogSharer
import com.jupydroid.app.domain.port.ExplorerSettingsRepository
import com.jupydroid.app.domain.port.ExternalLinkOpener
import com.jupydroid.app.domain.port.InstallScripts
import com.jupydroid.app.domain.port.KernelSpecs
import com.jupydroid.app.domain.port.LanguageServerPort
import com.jupydroid.app.domain.port.LauncherSettingsRepository
import com.jupydroid.app.domain.port.LicenceDocuments
import com.jupydroid.app.domain.port.PlatformNightMode
import com.jupydroid.app.domain.port.RemoteImageReader
import com.jupydroid.app.domain.port.SharedDocumentReader
import com.jupydroid.app.domain.port.SpaceEnvironmentCreation
import com.jupydroid.app.domain.port.SpaceEnvironments
import com.jupydroid.app.domain.port.SpaceKernelRegistration
import com.jupydroid.app.domain.port.SpaceRepository
import com.jupydroid.app.domain.port.SpaceServers
import com.jupydroid.app.domain.port.SpaceShell
import com.jupydroid.app.domain.port.SpaceSizes
import com.jupydroid.app.domain.port.TerminalSettingsRepository
import com.jupydroid.app.domain.port.ThemeSettingsRepository
import com.jupydroid.app.domain.port.WheelIndex
import com.jupydroid.extension.api.DocumentContribution
import com.jupydroid.extension.api.SidePanelContribution
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Duration.Companion.seconds

/**
 * Manual composition root, in `:app` - the one module that sees every extension module (ADR-0104).
 * Constructed once in MainActivity and passed down. Every port defaults to its fake, which is what
 * tests get for free and what a device with no runnable Space keeps, so the UI works where the
 * runtime cannot.
 *
 * The dependencies travel grouped by lifecycle: [runtime] holds the Space-facing ports, [settings]
 * the app-wide preferences, [platform] the platform and diagnostic boundaries, and [wiring] the
 * per-Space factory, extensions and startup pre-read. [applicationScope] stays beside them because
 * it is the container's own lifetime.
 */
class AppContainer(
  /** The process-lifetime ports that reach installed Spaces and their servers. */
  val runtime: AppRuntimePorts = AppRuntimePorts(),
  /** The process-lifetime preferences shared by every screen. */
  val settings: AppSettingsPorts = AppSettingsPorts(),
  /** The process-lifetime ports that hand work to the platform or external services. */
  val platform: AppPlatformPorts = AppPlatformPorts(),
  /** The process-lifetime wiring that is not a port. */
  val wiring: AppProcessWiring = AppProcessWiring(),
  /**
   * For work that must finish after the screen that asked for it is gone - closing a notebook
   * flushes its last edit and closes its socket from here, because `viewModelScope` is already
   * cancelled by then. It lives on the container because an external scope belongs to something
   * longer-lived than the screen, which is what the composition root is.
   */
  val applicationScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
  val languageServer: LanguageServerPort get() = runtime.languageServer
  val languageServerClients: LanguageServerClients get() = runtime.languageServerClients
  val spaceServers: SpaceServers get() = runtime.spaceServers
  val spaceRepository: SpaceRepository get() = runtime.spaceRepository
  val spaceEnvironments: SpaceEnvironments get() = runtime.spaceEnvironments
  val stoppedSpaceKernelSpecs: KernelSpecs get() = runtime.stoppedSpaceKernelSpecs
  val spaceSizes: SpaceSizes get() = runtime.spaceSizes
  val spaceShell: SpaceShell get() = runtime.spaceShell
  val spaceEnvironmentCreation: SpaceEnvironmentCreation get() = runtime.spaceEnvironmentCreation
  val spaceKernelRegistration: SpaceKernelRegistration get() = runtime.spaceKernelRegistration
  val installScripts: InstallScripts get() = runtime.installScripts
  val editorSettings: EditorSettingsRepository get() = settings.editorSettings
  val terminalSettings: TerminalSettingsRepository get() = settings.terminalSettings
  val explorerSettings: ExplorerSettingsRepository get() = settings.explorerSettings
  val themeSettings: ThemeSettingsRepository get() = settings.themeSettings
  private val platformNightMode: PlatformNightMode get() = settings.platformNightMode
  val launcherSettings: LauncherSettingsRepository get() = settings.launcherSettings
  val appIcon: AppIconRepository get() = settings.appIcon
  val licenceDocuments: LicenceDocuments get() = platform.licenceDocuments
  val externalLinkOpener: ExternalLinkOpener get() = platform.externalLinkOpener
  val sharedDocumentReader: SharedDocumentReader get() = platform.sharedDocumentReader
  val remoteImageReader: RemoteImageReader get() = platform.remoteImageReader
  val wheelIndex: WheelIndex get() = platform.wheelIndex
  val errorLog: ErrorLog get() = platform.errorLog
  val errorLogSharer: ErrorLogSharer get() = platform.errorLogSharer

  private val extensions = wiring.extensions

  /** Every extension's side panels, in the order the extensions were given - see `railOrder`. */
  val sidePanelContributions: List<SidePanelContribution> = extensions.flatMap { it.sidePanels }

  /** Every extension's documents, by suffix; the first to claim a suffix opens it - see `claiming`. */
  val documentContributions: List<DocumentContribution> = extensions.flatMap { it.documents }

  init {
    applicationScope.launch { wiring.preReadServerImports() }
    applicationScope.launch { pushThemeToPlatform() }
    applicationScope.launch { errorLog.prune() }
    applicationScope.launch {
      ExitReasonRecorder(platform.processExits, errorLog, platform.errorLogOrigin).recordUnreported()
    }
  }

  /**
   * For the process's life, because the platform keeps what it is told across launches: only a
   * changed choice is pushed, so a rewrite of the same one costs no configuration change.
   */
  private suspend fun pushThemeToPlatform() {
    themeSettings.observeSettings().map { it.override }.distinctUntilChanged().collect(platformNightMode::follow)
  }

  /**
   * Every run the app has in flight, counted from the tap - one object, because the question
   * "is anything running" is asked of the app and not of one notebook. Handed to every editor and
   * read by [idleServerStopper].
   */
  val activeCellRuns = ActiveCellRuns()

  /**
   * How many terminals this process has opened and not yet closed, in every Space. Moved by each
   * Space's [EnteredSpacePorts.terminalGateway], read by [idleServerStopper].
   */
  val activeTerminals = ActiveTerminals()

  /**
   * Breakpoints set on any open notebook's cells, kept for the app's life rather than one
   * notebook's `EditorViewModel` - see [NotebookBreakpoints]'s own doc for why.
   */
  val notebookBreakpoints = NotebookBreakpoints()

  private val portsBySpace = ConcurrentHashMap<String, EnteredSpacePorts>()

  /**
   * The ports [spaceId] binds, built on its first entry and the same object on every one after:
   * two sets for one Space would be two recents lists over one file and two notebook caches over
   * one tree.
   *
   * ```
   * appContainer.portsOf(backStack.enteredSpaceId()).notebookRepository
   * ```
   */
  fun portsOf(spaceId: String): EnteredSpacePorts = portsBySpace.computeIfAbsent(spaceId) {
    val ports = wiring.enteredSpacePorts(it, activeTerminals)
    ports.also(::stopSessionsOfDeletedFiles)
  }

  /**
   * Started with the ports and not by a screen: the explorer and the tab strip both remove files,
   * a notebook's kernel outlives its tab, and the ports live for the process - so the watch that
   * ends a deleted file's session has to as well.
   */
  private fun stopSessionsOfDeletedFiles(ports: EnteredSpacePorts) {
    DeletedDocumentSessions(ports.workspaceFiles.changes, ports.kernelSessions).watchIn(applicationScope)
  }

  /**
   * Stop every running Space's server when the app goes away - but only once nothing is still running,
   * a live terminal included. `JupydroidApplication` drives it from `ProcessLifecycleOwner`'s
   * ON_STOP/ON_START; the counters the stopper reads are moved by every run for the whole of its
   * life, kernel start included, and by every terminal for the whole of its life, so a
   * backgrounded computation or an open shell keeps its server until it is done.
   */
  val idleServerStopper = IdleServerStopper(
    scope = applicationScope,
    cellsInFlight = activeCellRuns.inFlight,
    terminalsOpen = activeTerminals.open,
    // The rule for a subprocess the Space owns: the language server dies with the Space too -
    // every Space's, as every server goes - so backgrounded with nothing running, none of them
    // keeps ~60 MB of interpreter alive alone.
    stopServer = {
      spaceServers.stopAll()
      languageServer.stopAll()
    },
    grace = IDLE_STOP_GRACE,
  )

  private companion object {
    /**
     * Half a minute of being left alone, then the server goes. Chosen on the measurement rather
     * than on taste: bringing it back costs ~1-3 s of server + kernel start and ~7 s tap to
     * answer on the tablet, against ~130 MB held by a server nobody is using.
     * The server's own idle timeouts already cover the app that is *open* and idle; this one is
     * for the app that is left.
     */
    val IDLE_STOP_GRACE = 30.seconds
  }
}
