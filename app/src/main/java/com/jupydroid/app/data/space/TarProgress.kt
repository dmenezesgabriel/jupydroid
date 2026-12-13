package com.jupydroid.app.data.space

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * The fraction of an archive consumed so far, handed to the caller **off the decoder's own path**:
 * the callback is a UI update, and a decoder that awaited it would stop reading while the frame
 * that draws the bar is drawn.
 *
 * Fractions are offered as the decoder passes each entry. The channel is conflated, so a slow
 * callback skips the readings in between rather than holding the decode back - the fraction is
 * rising either way, and only the last one matters to a person watching.
 *
 * ```
 * val progress = TarProgress(onProgress, this)
 * progress.offer(0.5f)
 * progress.finish()   // drains what is left and returns once the caller has seen it
 * ```
 */
internal class TarProgress(private val onProgress: suspend (Float) -> Unit, scope: CoroutineScope) {
  private val fractions = Channel<Float>(Channel.CONFLATED)
  private val reporting = scope.launch { for (fraction in fractions) onProgress(fraction) }

  /** Offers [fraction], or nothing when the archive cannot say how long it is. */
  fun offer(fraction: Float?) {
    fraction?.let { fractions.trySend(it) }
  }

  /** Stops offering and returns once every fraction still pending has reached [onProgress]. */
  suspend fun finish() {
    fractions.close()
    reporting.join()
  }
}
