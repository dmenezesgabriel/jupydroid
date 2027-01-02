package com.jupydroid.app.di

import com.jupydroid.app.domain.model.ErrorLogEntry
import com.jupydroid.app.domain.model.ErrorLogSummary
import com.jupydroid.app.domain.port.ErrorLog

/**
 * The log this device has, built by the call that first needs it.
 *
 * `DiskErrorLog` writes into the app-specific directory on external storage, and asking the platform
 * for that directory is what creates it - a disk write while the container is being built, and the
 * container is built on the thread that draws a launch's first frame. So the ask belongs to the call
 * that needs the log: a crash, the prune a container starts, or the Diagnostics screen. Nothing
 * reaches the directory before one of those happens
 * (ADR-0234).
 *
 * **No `by delegate` delegation on the class**: Kotlin evaluates a supertype delegation
 * expression eagerly at construction, which would build the log - and create its directory - on
 * the launch-frame thread. The four one-line overrides keep the lazy field the point of this class;
 * only `append` carries a parameter, so the pass-through census sees one row here.
 *
 * ```
 * LazyErrorLog { getExternalFilesDir(null)?.let(::DiskErrorLog) ?: FakeErrorLog() }
 * ```
 */
internal class LazyErrorLog(private val create: () -> ErrorLog) : ErrorLog {
  /** One log, however many callers arrive at once: a second instance would be a second writer per day. */
  private val delegate by lazy(LazyThreadSafetyMode.SYNCHRONIZED, create)

  override suspend fun append(entry: ErrorLogEntry) = delegate.append(entry)

  override suspend fun prune() = delegate.prune()

  override suspend fun summary(): ErrorLogSummary = delegate.summary()

  override suspend fun clear() = delegate.clear()
}
