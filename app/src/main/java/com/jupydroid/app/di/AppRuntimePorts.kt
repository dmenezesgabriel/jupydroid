package com.jupydroid.app.di

import com.jupydroid.app.data.fake.FakeInstallScripts
import com.jupydroid.app.data.fake.FakeKernelSpecs
import com.jupydroid.app.data.fake.FakeLanguageServerPort
import com.jupydroid.app.data.fake.FakeSpaceEnvironmentCreation
import com.jupydroid.app.data.fake.FakeSpaceEnvironments
import com.jupydroid.app.data.fake.FakeSpaceKernelRegistration
import com.jupydroid.app.data.fake.FakeSpaceRepository
import com.jupydroid.app.data.fake.FakeSpaceServers
import com.jupydroid.app.data.fake.FakeSpaceShell
import com.jupydroid.app.data.fake.FakeSpaceSizes
import com.jupydroid.app.domain.model.LanguageServerClients
import com.jupydroid.app.domain.port.InstallScripts
import com.jupydroid.app.domain.port.KernelSpecs
import com.jupydroid.app.domain.port.LanguageServerPort
import com.jupydroid.app.domain.port.SpaceEnvironmentCreation
import com.jupydroid.app.domain.port.SpaceEnvironments
import com.jupydroid.app.domain.port.SpaceKernelRegistration
import com.jupydroid.app.domain.port.SpaceRepository
import com.jupydroid.app.domain.port.SpaceServers
import com.jupydroid.app.domain.port.SpaceShell
import com.jupydroid.app.domain.port.SpaceSizes

/**
 * The process-lifetime ports that reach installed Spaces and their servers.
 *
 * Every port defaults to its fake, which is what tests get for free and what a device with no
 * runnable Space keeps, so the UI works where the runtime cannot.
 */
data class AppRuntimePorts(
  /**
   * The Space's `pylsp` over stdio - one process per Space, started on the port's first call and
   * stopped beside the server. Its fake answers canned completions so the popup composes
   * on a device with no Space.
   */
  val languageServer: LanguageServerPort = FakeLanguageServerPort(),
  /**
   * How many notebooks on a Space hold [languageServer] - the count that ends its process when the
   * last one closes, shared by every editor the app builds.
   */
  val languageServerClients: LanguageServerClients = LanguageServerClients(),
  /**
   * Every Space's server, several at once, and which are running - what the home's Run and Stop
   * act on and its Running/Stopped reads.
   */
  val spaceServers: SpaceServers = FakeSpaceServers(),
  /**
   * The Spaces on this device - their records, not their processes. Needs no runtime, so the app
   * wires it real everywhere; the fake here holds base alone, as an installed device does.
   */
  val spaceRepository: SpaceRepository = FakeSpaceRepository(),
  /**
   * The Python environments in each Space's workspace, which its Settings lists. Read off disk, so
   * the app wires it real everywhere, as it does [spaceRepository].
   */
  val spaceEnvironments: SpaceEnvironments = FakeSpaceEnvironments(),
  /**
   * Any Space's kernelspecs as its disk holds them, and the default its Settings chose - what the
   * home's Settings picks that default among. Read off disk, so the app wires it real everywhere.
   */
  val stoppedSpaceKernelSpecs: KernelSpecs = FakeKernelSpecs(),
  /**
   * How big each Space's tree is, which its row reads. Read off disk, so the app wires it real
   * everywhere, as it does [spaceRepository]; the fake holds base weighing nothing.
   */
  val spaceSizes: SpaceSizes = FakeSpaceSizes(),
  /**
   * A stopped Space's proot shell, which the Settings' harness installs and probes run through.
   * Null on a device that cannot run a Space becomes the fake, as every Space-backed port does.
   */
  val spaceShell: SpaceShell = FakeSpaceShell(),
  /**
   * A project environment's create inside a Space - the `jupydroid-env` run with its progress
   * streamed. Real where [spaceShell] is; the fake answers the flow without a Space.
   */
  val spaceEnvironmentCreation: SpaceEnvironmentCreation = FakeSpaceEnvironmentCreation(),
  /**
   * An interpreter's register inside a Space - the `jupydroid-env register` run with its output
   * streamed. Real where [spaceShell] is; the fake answers the flow without a Space.
   */
  val spaceKernelRegistration: SpaceKernelRegistration = FakeSpaceKernelRegistration(),
  /**
   * The install script each installable catalog entry ships - APK data, so real on every device,
   * the fake only where a test has no assets behind it.
   */
  val installScripts: InstallScripts = FakeInstallScripts(),
)
