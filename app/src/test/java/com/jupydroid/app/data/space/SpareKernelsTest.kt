@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.data.space

import com.jupydroid.app.domain.port.ServerConnection
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A spare kernel's retirement is an optimisation's tidy-up, so it reports both ways round: ended, or
 * refused by the server with the status it sent. The refusal branch is the one nothing else reaches -
 * `SpaceServerTest` retires a spare through a server that answers - and a quiet branch is a failure
 * nobody can diagnose from the log later.
 */
class SpareKernelsTest {
  private val log = RecordingSpaceLifecycleLog()
  private val connection = ServerConnection(baseUrl = "http://127.0.0.1:8888/", port = 8888, token = "t")
  private val spare = BareKernel(kernelId = "spare-1", kernelName = "python3")

  private fun sparesThatEndWith(shutdown: suspend () -> Unit) = SpareKernelLifecycle(
    start = { spare },
    shutdown = { _, _ -> shutdown() },
  )

  @Test
  fun retire_reportsTheSpareItEnded() = runTest {
    val spares = SpareKernels(this, sparesThatEndWith {}, log)

    spares.prestart(connection)
    advanceUntilIdle()
    spares.retire()
    advanceUntilIdle()

    val retired = log.fieldsOf(KernelLog.SPARE_RETIRED)
    assertEquals("spare-1", retired["kernelId"])
    val failures = log.failures
    assertTrue("failures reported: $failures", failures.isEmpty())
  }

  /** A `DELETE` the server refused leaves the kernel it named in the log, with what refused it. */
  @Test
  fun retire_logsARefusedShutdownWithItsFailure() = runTest {
    val refused = IllegalStateException("DELETE api/kernels/spare-1 answered 409 Conflict")
    val spares = SpareKernels(this, sparesThatEndWith { throw refused }, log)

    spares.prestart(connection)
    advanceUntilIdle()
    spares.retire()
    advanceUntilIdle()

    assertEquals(listOf(KernelLog.SPARE_RETIRE_FAILED), log.failures)
    assertEquals("the spare still to be retired", 0, log.countOf(KernelLog.SPARE_RETIRED))
  }
}
