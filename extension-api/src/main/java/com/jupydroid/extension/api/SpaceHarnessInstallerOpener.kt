package com.jupydroid.extension.api

/**
 * Opens the entered Space's Settings at its Harnesses section, where a Chat harness is installed.
 *
 * A Space's harness installs only while the Space is stopped (ADR-0168), so the host stops that
 * Space first when it runs and then leaves the workspace through the dirty-document gate for its
 * Settings dialog, with the Harnesses section brought into view.
 *
 * ```
 * host.harnessInstaller.open()
 * ```
 */
public fun interface SpaceHarnessInstallerOpener {
  /** Leaves for the entered Space's Settings at Harnesses, stopping that Space first when it runs. */
  public fun open()
}
