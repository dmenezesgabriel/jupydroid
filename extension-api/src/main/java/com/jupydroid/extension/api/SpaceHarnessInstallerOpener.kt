package com.jupydroid.extension.api

/**
 * Opens the entered Space's Settings at its Harnesses section, where a Chat harness is installed.
 *
 * A Space's harness installs only while the Space is stopped (ADR-0168), so when the entered Space
 * runs the host first asks whether to stop it, naming that running kernels and terminals will end;
 * Cancel leaves the workspace and the Space as they are. Once stopped, or when it was already
 * stopped, the host leaves through the dirty-document gate for the Space's Settings dialog, with
 * the Harnesses section brought into view.
 *
 * ```
 * host.harnessInstaller.open()
 * ```
 */
public fun interface SpaceHarnessInstallerOpener {
  /** Leaves for the entered Space's Settings at Harnesses, asking first when that Space runs. */
  public fun open()
}
