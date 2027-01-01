package com.jupydroid.app

import com.jupydroid.extension.api.SpaceHarnessInstallerOpener

/** The composition's own facts an extension host is built from: where it is and what it can ask. */
internal data class ContributionHostSources(
  val browsedDirectory: String,
  val notebookCells: OpenNotebookCells,
  val openDocument: (String) -> Unit,
  val harnessInstaller: SpaceHarnessInstallerOpener,
)
