package com.jupydroid.app.data.space

import com.jupydroid.app.domain.model.Space
import com.jupydroid.app.domain.port.ServerLauncher
import kotlinx.coroutines.CoroutineScope

/**
 * What one [SpaceServer] is built from: the Space it runs, how that Space is installed, the
 * launcher that starts its server, the scope that watches it, and where its Running flag is
 * reported.
 *
 * ```
 * val server = SpaceServer(SpaceServerSetup(BASE_SPACE, install, launcher, scope) { running += it })
 * ```
 */
class SpaceServerSetup(
  val space: Space,
  val installSpace: suspend () -> Unit,
  val launcher: ServerLauncher,
  val watchScope: CoroutineScope,
  val reportRunning: (Boolean) -> Unit,
)
