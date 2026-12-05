package com.jupydroid.app.data.fake

import com.jupydroid.app.domain.port.SiblingProotEvent
import com.jupydroid.app.domain.port.SiblingProotLaunch
import com.jupydroid.app.domain.port.SiblingProotLauncher
import com.jupydroid.app.domain.port.SiblingProotProcess
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

/** Stub [SiblingProotLauncher]; `ProotSiblingLauncher` is the real ProcessBuilder/proot one. */
class FakeSiblingProotLauncher(
  /** The events the next launch's process emits; default is an immediate clean exit. */
  var events: Flow<SiblingProotEvent> = flowOf(SiblingProotEvent.Exited(0)),
) : SiblingProotLauncher {
  /** The last request handed over - what the session's translation produced. */
  var launch: SiblingProotLaunch? = null
    private set

  /** The process the last [launch] returned - where stdin writes, signals and destroys land. */
  var process: FakeSiblingProotProcess? = null
    private set

  override fun launch(launch: SiblingProotLaunch): SiblingProotProcess {
    this.launch = launch
    return FakeSiblingProotProcess(events).also { process = it }
  }
}
