package com.jupydroid.app.data.space

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.io.File

/**
 * Re-adds the packages an image replacement recorded, one `apk add` per name, through the Space's
 * own bounded shell.
 *
 * The record is [ApkWorldRecord]'s; this class only acts on it, so a start and an image swap can
 * be read apart. A name leaves the record only once apk exited 0, and everything else stays for
 * the next start - an offline update restores what it can and retries the rest (ADR-0231).
 */
internal class ApkWorldRestore(private val record: ApkWorldRecord = ApkWorldRecord()) {
  /**
   * Re-adds every package the record names, one `apk add` per name.
   *
   * One command per name rather than one for all of them: `apk add a b c` resolves the whole
   * request first, so a single name the new image's repositories no longer carry would install
   * none of them and keep every name pending forever.
   */
  suspend fun restorePending(
    spaceDir: File,
    run: suspend (String) -> ProcessOutcome,
    log: SpaceLifecycleLog = SpaceLifecycleLog.Silent,
  ) {
    val pending = record.pending(spaceDir)
    val names = pending.sortedNames()
    if (names.isEmpty()) return
    val restored = names.filter { name -> restoreOne(spaceDir, name, run, log) }
    if (restored.size == names.size) {
      log.reached("apk restore finished", mapOf("packages" to restored.joinToString(",")))
    }
  }

  /**
   * [restorePending] launched on [scope] instead of awaited: the first start after an image
   * replacement must not wait on the network to bring the server up (ADR-0231).
   *
   * ```
   * ApkWorldRestore().restorePendingInBackground(applicationScope, spaceDir, run = bounded run)
   * ```
   */
  fun restorePendingInBackground(
    scope: CoroutineScope,
    spaceDir: File,
    run: suspend (String) -> ProcessOutcome,
    log: SpaceLifecycleLog = SpaceLifecycleLog.Silent,
  ) {
    scope.launch { restorePending(spaceDir, run, log) }
  }

  /**
   * Whether apk added [name]; a success drops it from the record, a failure keeps that one name.
   *
   * A shell that cannot start at all is reported through [SpaceLifecycleLog.failed] and leaves
   * the name pending: this runs on the application scope, where a thrown exception would end the
   * app rather than a screen.
   */
  private suspend fun restoreOne(
    spaceDir: File,
    name: String,
    run: suspend (String) -> ProcessOutcome,
    log: SpaceLifecycleLog,
  ): Boolean {
    val attempted = runCatching { run(apkAddCommand(name)) }
    val outcome = attempted.getOrNull()
    if (outcome?.succeeded == true) {
      record.remove(spaceDir, name)
      return true
    }
    reportFailure(name, attempted, log)
    return false
  }

  /** One line for a name that did not come back: why apk refused it, or why the shell never ran. */
  private fun reportFailure(name: String, attempted: Result<ProcessOutcome>, log: SpaceLifecycleLog) {
    attempted.fold(
      onSuccess = { outcome -> log.reached("apk restore failed", failureFields(name, outcome)) },
      onFailure = { cause -> log.failed("apk restore could not run $name", cause) },
    )
  }

  /** apk's own words, tail first - the reason is at the end of a failed resolve. */
  private fun failureFields(name: String, outcome: ProcessOutcome): Map<String, String> {
    val code = outcome.exitCode
    val text = outcome.output
    return mapOf("package" to name, "exitCode" to "$code", "output" to text.takeLast(LOG_OUTPUT_TAIL))
  }

  /** The one package, as [ApkWorld] parsed it - its alphabet is what makes this safe to build. */
  private fun apkAddCommand(name: String): String = "apk add --no-cache $name"

  private companion object {
    /** The failure log's share of apk's output - the tail is where apk puts the reason. */
    const val LOG_OUTPUT_TAIL = 400
  }
}
