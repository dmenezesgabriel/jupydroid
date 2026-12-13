package com.jupydroid.app.data.space

/**
 * Answers all three request kinds from one script. The gateway filters by `msg_type`, so the
 * execution frames are invisible to a completion, the completion reply is invisible to an
 * execution, and the history reply is invisible to both - the same indifference a real kernel's
 * shared channel demands.
 */
internal fun everyReplyKind(parent: String): List<String> = KernelFrames.successfulExecution(parent) +
  KernelFrames.completeReply(parent, listOf("print"), 0, 3) +
  KernelFrames.historyReply(parent, listOf("2 + 2"))
