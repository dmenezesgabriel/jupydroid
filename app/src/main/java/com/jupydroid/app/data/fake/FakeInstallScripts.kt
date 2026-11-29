package com.jupydroid.app.data.fake

import com.jupydroid.app.domain.model.CatalogEntry
import com.jupydroid.app.domain.port.InstallScripts

/**
 * A [InstallScripts] whose every answer is a stand-in script, so a screen test expands and "runs"
 * an entry's install where no APK assets stand behind it. `AppContainer`'s default, like every
 * port's fake.
 */
class FakeInstallScripts : InstallScripts {
  override suspend fun installScript(entry: CatalogEntry): String = """
    #!/bin/sh
    # FakeInstallScripts' stand-in: no APK assets exist here, so this text is what a screen
    # test reads where the real script would be shown and run.
    echo "fake install of ${entry.executable}"
  """.trimIndent()
}
