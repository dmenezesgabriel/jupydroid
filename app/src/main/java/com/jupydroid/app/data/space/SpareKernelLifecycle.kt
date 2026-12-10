package com.jupydroid.app.data.space

import com.jupydroid.app.domain.port.ServerConnection

/**
 * The two things a Space's spare kernel needs from a running server: how to start one, and how to
 * end one that no session bound (ADR-0080, ADR-0214).
 *
 * One object rather than two lambdas so a spare cannot be started by a party that has no way to end
 * it - the shape that left an unbound kernel in `GET api/kernels` with no stop addressing it.
 *
 * ```
 * SpareKernelLifecycle(
 *   start = { connection -> OkHttpKernelLifecycle(connection).startBareKernel() },
 *   shutdown = { connection, kernel -> OkHttpKernelLifecycle(connection).shutdownBareKernel(kernel.kernelId) },
 * )
 * ```
 */
class SpareKernelLifecycle(
  /** `POST api/kernels` for the server's default kernel, at the workspace root. */
  val start: suspend (ServerConnection) -> BareKernel,
  /** `DELETE api/kernels/<id>` for a spare the first session could not bind. */
  val shutdown: suspend (ServerConnection, BareKernel) -> Unit,
)

/**
 * The base Space's spare: started while the user walks to the first cell (ADR-0080), and ended when
 * the first session cannot bind it (ADR-0214).
 */
fun baseSpaceSpareKernel() = SpareKernelLifecycle(
  start = { connection -> OkHttpKernelLifecycle(connection).startBareKernel() },
  shutdown = { connection, kernel -> OkHttpKernelLifecycle(connection).shutdownBareKernel(kernel.kernelId) },
)
