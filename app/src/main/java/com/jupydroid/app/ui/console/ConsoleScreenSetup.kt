package com.jupydroid.app.ui.console

import androidx.compose.runtime.Immutable
import com.jupydroid.app.domain.port.EditorSettingsRepository
import com.jupydroid.app.domain.port.WorkspaceRepository

/**
 * The collaborators a Console screen is built from: the editor settings its prompt follows, the
 * session path a relative link resolves against, and the workspace links are followed in.
 *
 * `WorkspaceDestinations` builds it where the ports already sit, so the screen's signature names one
 * value rather than three (ADR-0241).
 *
 * ```
 * ConsoleScreenSetup(container.editorSettings, console.sessionPath, ports.workspaceRepository)
 * ```
 */
@Immutable
data class ConsoleScreenSetup(
  /** `fileeditor:toggle-…-universal` reaches the Console too - its field's rules come from here. */
  val editorSettingsRepository: EditorSettingsRepository,
  /** The session's path, which a relative link in an output is resolved against. */
  val sessionPath: String,
  val workspaceRepository: WorkspaceRepository,
)
