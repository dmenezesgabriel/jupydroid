package com.jupydroid.app

import com.jupydroid.extension.api.SpaceHarnessInstallerOpener

/** Records every ask to open a Space's harness installer, for a test that asserts the pointer asks. */
class RecordingSpaceHarnessInstallerOpener : SpaceHarnessInstallerOpener {
  var opens: Int = 0
    private set

  override fun open() {
    opens++
  }
}
