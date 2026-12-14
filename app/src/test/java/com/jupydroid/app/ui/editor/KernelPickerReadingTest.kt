package com.jupydroid.app.ui.editor

import com.jupydroid.app.domain.model.KernelPickGroup
import com.jupydroid.app.domain.model.KernelPickOption
import com.jupydroid.app.domain.port.KernelChoice
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * The kernel picker's readings are one value when the same dialog is read twice.
 *
 * [KernelPickerDialog] took six parameters - these four readings and its two acts - and the
 * readings travel as [KernelPickerReading] while the acts stay parameters (ADR-0239).
 *
 * ```
 * KernelPickerDialog(reading = KernelPickerReading(groups = …, notebookTitle = "Data.ipynb"), …)
 * ```
 */
class KernelPickerReadingTest {
  @Test
  fun theSameReadingTwiceIsOneValue() {
    val first = reading()
    val second = reading()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** The groups are every option the dialog lists. */
  @Test
  fun anotherGroupListIsAnotherReading() {
    assertNotEquals(
      reading(),
      reading().copy(
        groups = listOf(
          KernelPickGroup("Use No Kernel", listOf(KernelPickOption(text = "No Kernel", choice = null))),
        ),
      ),
    )
  }

  /** The notebook title names the file the picker is choosing for. */
  @Test
  fun anotherNotebookTitleIsAnotherReading() {
    assertNotEquals(reading(), reading().copy(notebookTitle = "Other.ipynb"))
  }

  /** Whether a kernel is bound decides the cancel label and which row is marked. */
  @Test
  fun anotherKernelStateOrDisplayNameIsAnotherReading() {
    assertNotEquals(reading(), reading().copy(noKernel = true))
    assertNotEquals(reading(), reading().copy(kernelDisplayName = "Other Kernel"))
  }

  private fun reading() = KernelPickerReading(
    groups = groups,
    notebookTitle = "Data.ipynb",
    noKernel = false,
    kernelDisplayName = "Python 3",
  )

  private val groups: List<KernelPickGroup> = listOf(
    KernelPickGroup(
      "Start python Kernel",
      listOf(KernelPickOption(text = "Python 3", choice = KernelChoice.Spec("python3"), selected = true)),
    ),
  )
}
