package com.jupydroid.app.di

import com.jupydroid.app.data.fake.FakeErrorLog
import com.jupydroid.app.data.fake.FakeErrorLogSharer
import com.jupydroid.app.data.fake.FakeExternalLinkOpener
import com.jupydroid.app.data.fake.FakeLicenceDocuments
import com.jupydroid.app.data.fake.FakeProcessExits
import com.jupydroid.app.data.fake.FakeRemoteImageReader
import com.jupydroid.app.data.fake.FakeSharedDocumentReader
import com.jupydroid.app.data.fake.FakeWheelIndex
import com.jupydroid.app.domain.model.ErrorLogOrigin
import com.jupydroid.app.domain.port.ErrorLog
import com.jupydroid.app.domain.port.ErrorLogSharer
import com.jupydroid.app.domain.port.ExternalLinkOpener
import com.jupydroid.app.domain.port.LicenceDocuments
import com.jupydroid.app.domain.port.ProcessExits
import com.jupydroid.app.domain.port.RemoteImageReader
import com.jupydroid.app.domain.port.SharedDocumentReader
import com.jupydroid.app.domain.port.WheelIndex

/**
 * The process-lifetime ports that hand work to the platform or external services.
 *
 * They sit beside the error log and exit records because both are process-wide boundaries: the
 * app reads or writes them once for the process, not per Space.
 */
data class AppPlatformPorts(
  /** The licence files that travel with the APK, which the Licences screen lists - see [LicenceDocuments]. */
  val licenceDocuments: LicenceDocuments = FakeLicenceDocuments(),
  /** Where a rendered link's web address goes when it is tapped - see [ExternalLinkOpener]. */
  val externalLinkOpener: ExternalLinkOpener = FakeExternalLinkOpener(),
  /** Where a notebook another app hands over is read from - see [SharedDocumentReader]. */
  val sharedDocumentReader: SharedDocumentReader = FakeSharedDocumentReader(),
  /** Where a rendered image's web address is fetched from - see [RemoteImageReader]. */
  val remoteImageReader: RemoteImageReader = FakeRemoteImageReader(),
  /** What a PyPI package publishes, so a `%pip` miss is explained from PyPI's own files - see [WheelIndex]. */
  val wheelIndex: WheelIndex = FakeWheelIndex(),
  /** Where the app's crashes and errors are recorded - see [ErrorLog]. */
  val errorLog: ErrorLog = FakeErrorLog(),
  /** How the error log is offered to another app - see [ErrorLogSharer]. */
  val errorLogSharer: ErrorLogSharer = FakeErrorLogSharer(),
  /** How earlier processes ended, read into [errorLog] as the process starts - see [ProcessExits]. */
  val processExits: ProcessExits = FakeProcessExits(),
  /** Which build the exit entries are written for; blank where nothing built it, as in a test. */
  val errorLogOrigin: ErrorLogOrigin = ErrorLogOrigin(appVersion = "", deviceModel = "", androidVersion = ""),
)
