package com.jupydroid.app.data.space

/**
 * The stages the execute path reports, as constants so a log line and the code that writes it can
 * be found from each other.
 *
 * Named after the question each one answers when a cell has stopped and nobody knows why:
 *
 * ```
 * adb logcat -s JupydroidSpace | grep kernel. | jq -c 'select(.stage|startswith("kernel"))'
 * ```
 *
 * | stage | answers |
 * |---|---|
 * | [SESSION_REQUESTED] | a notebook asked the server for a kernel - the start of the spawn |
 * | [SESSION_OPENED] | which kernel this notebook is bound to |
 * | [SOCKET_OPENED] | the app asked for a connection |
 * | [SOCKET_CONNECTED] | the server accepted it - absent means the handshake never finished |
 * | [SOCKET_ENDED] | it went away, and what the server said |
 * | [FRAME_RECEIVED] | the kernel is talking, and whether anyone was listening |
 * | [FRAME_DROPPED] | it talked and the buffer refused it, which loses output silently |
 * | [EXECUTE_REQUEST] | the request left the app - `enqueued`, which is weaker than delivered |
 * | [EXECUTE_COMPLETE] | the cell finished, rather than being abandoned |
 *
 * A stall shows as `EXECUTE_REQUEST` with no `FRAME_RECEIVED` after it (nothing came back), or
 * with frames whose `subscribers` is `0` (it came back and was thrown away). Those are opposite
 * defects and the sightings that predate this log could not tell them apart.
 *
 * **The ordering is itself worth reading.** On every device capture so far [EXECUTE_REQUEST]
 * precedes [SOCKET_CONNECTED]: the app hands the frame to OkHttp before the handshake finishes,
 * and OkHttp queues it. That is fine when the handshake then completes, and it is the obvious
 * candidate for a stall when it does not - a request enqueued against a socket that never
 * connects is waited on forever, with `enqueued: true` and no error anywhere.
 */
internal object KernelLog {
  /**
   * Reported before `POST api/sessions`, so the kernel's spawn is timed from the ask: the server
   * starts on the home's Run, and the walk to the first cell lies between it listening and this.
   */
  const val SESSION_REQUESTED = "kernel.session.requested"
  const val SESSION_OPENED = "kernel.session.opened"

  /** A `PATCH api/sessions` rebind: the session id survives, the kernel behind it changed. */
  const val SESSION_KERNEL_CHANGED = "kernel.session.kernel.changed"
  const val SOCKET_OPENED = "kernel.socket.opened"
  const val SOCKET_CONNECTED = "kernel.socket.connected"
  const val SOCKET_ENDED = "kernel.socket.ended"
  const val FRAME_RECEIVED = "kernel.frame.received"
  const val FRAME_DROPPED = "kernel.frame.dropped"
  const val EXECUTE_REQUEST = "kernel.execute.request"
  const val EXECUTE_COMPLETE = "kernel.execute.complete"

  /**
   * The `kernel_info` handshake, which had no line of its own until the sixth sighting.
   *
   * Every stall before that had to be read from an *absence* - no `kernel_info_reply` among the
   * frames - which cannot tell "the greeting was never sent" from "it was sent and ignored". Those
   * are different defects with different fixes, and these three stages say which.
   */
  const val GREET_SENT = "kernel.greet.sent"
  const val GREET_ANSWERED = "kernel.greet.answered"
  const val GREET_TIMED_OUT = "kernel.greet.timedout"

  /**
   * The recovery restart, which is the app replacing a kernel the user did not ask it to.
   *
   * Worth a line of its own even though [GREET_TIMED_OUT] precedes it: it is the point where a
   * reattached kernel's variables are discarded, and a trail that only showed the timeout would
   * leave "the app restarted my kernel" looking like the kernel died on its own.
   */
  const val GREET_RESTARTING = "kernel.greet.restarting"

  /**
   * A shutdown that found nothing to shut down: `DELETE api/sessions/<id>` answered 404.
   *
   * Not an error - the caller wanted the session gone and it is - but worth saying, because the
   * two ways to reach it are worth telling apart afterwards: the server culled the kernel on its
   * own, or the app is holding a session id from a server that has since been replaced.
   */
  const val SESSION_ALREADY_GONE = "kernel.session.alreadygone"

  /**
   * The Space's spare kernel (ADR-0080): started with its server, then bound by the first session
   * that suits it, or not. Without these lines a session that bound the spare would show its
   * `SOCKET_OPENED -> SOCKET_CONNECTED` window as a kernel that started in 0.1 s.
   */
  const val SPARE_STARTED = "kernel.spare.started"
  const val SPARE_FAILED = "kernel.spare.failed"
  const val SPARE_BOUND = "kernel.spare.bound"

  /**
   * A spare the first session could not bind, ended rather than left to the cull: it would
   * otherwise be a kernel in `GET api/kernels` that no stop reaches (ADR-0214).
   */
  const val SPARE_RETIRED = "kernel.spare.retired"

  /** The DELETE that retires a spare was refused; the spare stays a kernel until the server goes. */
  const val SPARE_RETIRE_FAILED = "kernel.spare.retirefailed"

  /** A session asked for the spare and the server started another kernel: the spare had died. */
  const val SPARE_MISSED = "kernel.spare.missed"
}
