package com.jupydroid.app.di

import com.jupydroid.app.domain.port.ErrorLogSharer

/**
 * The sharer this device has, built by the share that first offers the log.
 *
 * Its directory is the same app-specific one on external storage that `LazyErrorLog` resolves, and
 * asking for it is what creates it - so asking belongs to the tap that shares, not to the thread
 * that draws a launch's first frame
 * (ADR-0234).
 *
 * ```
 * LazyErrorLogSharer { getExternalFilesDir(null)?.let { IntentErrorLogSharer(context, it) } ?: FakeErrorLogSharer() }
 * ```
 */
internal class LazyErrorLogSharer(private val create: () -> ErrorLogSharer) : ErrorLogSharer {
  private val delegate by lazy(LazyThreadSafetyMode.SYNCHRONIZED, create)

  override suspend fun share() = delegate.share()
}
