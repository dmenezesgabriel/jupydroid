package com.jupydroid.app.ui.editor

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * What the indicator tells a screen reader, which is all a narrow bar has to assert on
 * ([KernelIndicator]'s own reason for putting the name, the state and the click on one node).
 *
 * The no-kernel word is not repeated beside itself: `noKernelName` is already the whole sentence
 * (`packages/apputils/src/sessioncontext.tsx:675-677`), so announcing "Kernel No Kernel" would
 * say it twice.
 */
class KernelIndicatorDescriptionTest {
  @Test
  fun aNotebookWithNoKernelSaysOnlyThat() {
    assertEquals("No Kernel", kernelDescription(KernelStatus.NO_KERNEL, "No Kernel"))
  }

  @Test
  fun aBoundKernelIsNamedAndItsStateSpoken() {
    assertEquals("Kernel Python 3: Busy", kernelDescription(KernelStatus.BUSY, "Python 3"))
  }

  @Test
  fun aKernelComingUpIsNamedToo() {
    assertEquals("Kernel Python 3: Starting", kernelDescription(KernelStatus.STARTING, "Python 3"))
  }
}
