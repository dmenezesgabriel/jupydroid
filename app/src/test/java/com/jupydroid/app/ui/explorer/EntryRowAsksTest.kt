package com.jupydroid.app.ui.explorer

import com.jupydroid.app.domain.model.WorkspaceEntry
import com.jupydroid.app.domain.model.WorkspaceEntryKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test
import java.time.Instant

/**
 * What a row asks its list is one value, and each act hands the row's entry to the list's own
 * function (ADR-0246). The list builds it once, so one value serves every row it draws.
 */
class EntryRowAsksTest {
  private val folder = WorkspaceEntry("reports", "reports", WorkspaceEntryKind.DIRECTORY, Instant.EPOCH)
  private val onOpen: (WorkspaceEntry) -> Unit = {}
  private val onRename: (WorkspaceEntry) -> Unit = {}
  private val onDelete: (WorkspaceEntry) -> Unit = {}

  @Test
  fun theSameActsTwiceAreOneValue() {
    val first = EntryRowAsks(onOpen, onRename, onDelete)
    val second = EntryRowAsks(onOpen, onRename, onDelete)

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  @Test
  fun everyActIsInTheValue() {
    val base = EntryRowAsks(onOpen, onRename, onDelete)

    assertNotEquals(base, EntryRowAsks({ _: WorkspaceEntry -> }, onRename, onDelete))
    assertNotEquals(base, EntryRowAsks(onOpen, { _: WorkspaceEntry -> }, onDelete))
    assertNotEquals(base, EntryRowAsks(onOpen, onRename, { _: WorkspaceEntry -> }))
  }

  /** The value is a carrier, not a filter: an entry the row names reaches the list's function unchanged. */
  @Test
  fun eachActReceivesTheEntryTheRowGave() {
    val opened = mutableListOf<WorkspaceEntry>()
    val renamed = mutableListOf<WorkspaceEntry>()
    val deleted = mutableListOf<WorkspaceEntry>()
    val asks = EntryRowAsks(onOpen = { opened += it }, onRename = { renamed += it }, onDelete = { deleted += it })

    asks.onOpen(folder)
    asks.onRename(folder)
    asks.onDelete(folder)

    assertEquals(listOf(folder), opened)
    assertEquals(listOf(folder), renamed)
    assertEquals(listOf(folder), deleted)
  }
}
