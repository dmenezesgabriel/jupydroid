package com.jupydroid.app.ui.explorer

import com.jupydroid.app.domain.model.WorkspaceEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * What the browser asks its caller is one value, and an act left out is the inert default rather
 * than a missing one (ADR-0246). [FilesPanel] builds it once, so the browser's own recomposition
 * skips while nothing it reads has changed.
 */
class ExplorerScreenAsksTest {
  private val onOpenFile: (WorkspaceEntry) -> Unit = {}
  private val onBrowsedDirectory: (String) -> Unit = {}

  @Test
  fun theSameActsTwiceAreOneValue() {
    val first = ExplorerScreenAsks(onOpenFile = onOpenFile, onBrowsedDirectory = onBrowsedDirectory)
    val second = ExplorerScreenAsks(onOpenFile = onOpenFile, onBrowsedDirectory = onBrowsedDirectory)

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  @Test
  fun aDifferentActIsADifferentValue() {
    val base = ExplorerScreenAsks(onOpenFile = onOpenFile)

    assertNotEquals(base, ExplorerScreenAsks(onOpenFile = { _: WorkspaceEntry -> }))
  }

  /** The screen draws its arrow only when a caller asks for one, so the default is no arrow at all. */
  @Test
  fun leavingBackOutDrawsNoArrow() {
    assertNull(ExplorerScreenAsks(onOpenFile = onOpenFile).onBack)
  }
}
