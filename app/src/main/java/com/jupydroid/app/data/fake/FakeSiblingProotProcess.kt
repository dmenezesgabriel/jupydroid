package com.jupydroid.app.data.fake

import com.jupydroid.app.domain.port.SiblingProotEvent
import com.jupydroid.app.domain.port.SiblingProotProcess
import kotlinx.coroutines.flow.Flow

/** Records everything done to it rather than touching a real process. */
class FakeSiblingProotProcess(private val events: Flow<SiblingProotEvent>) : SiblingProotProcess {
  val written = mutableListOf<ByteArray>()
  var stdinClosed = false
    private set
  val signals = mutableListOf<Int>()
  var destroyed = false
    private set

  override fun write(bytes: ByteArray) {
    written += bytes
  }

  override fun closeStdin() {
    stdinClosed = true
  }

  override fun signal(signal: Int) {
    signals += signal
  }

  override fun destroy() {
    destroyed = true
  }

  override fun events(): Flow<SiblingProotEvent> = events
}
