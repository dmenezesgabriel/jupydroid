package com.jupydroid.app.data.fake

import com.jupydroid.app.domain.port.InstallScripts
import com.jupydroid.app.domain.port.InstallScriptsContract

/**
 * The fake owes the port's contract too: `AppContainer` defaults to it, so every screen test
 * expands an entry's script through this and not through the APK's assets.
 */
class FakeInstallScriptsContractTest : InstallScriptsContract() {
  override fun scripts(): InstallScripts = FakeInstallScripts()
}
