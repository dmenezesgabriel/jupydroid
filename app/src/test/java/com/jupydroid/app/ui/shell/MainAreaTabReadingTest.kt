package com.jupydroid.app.ui.shell

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.ui.unit.dp
import com.jupydroid.app.DocumentOpening
import com.jupydroid.app.OpenDocument
import com.jupydroid.app.domain.model.TextEdit
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * One main-area tab's readings are one value when the same tab is read twice.
 *
 * [MainAreaTab] took twenty parameters - nine readings, ten acts and its modifier - and the
 * readings travel as [MainAreaTabReading] while the acts travel as [MainAreaTabAsks] (ADR-0239,
 * ADR-0240).
 *
 * ```
 * MainAreaTab(reading = MainAreaTabReading(icon = …, title = …), asks = …)
 * ```
 */
class MainAreaTabReadingTest {
  @Test
  fun theSameReadingTwiceIsOneValue() {
    val first = reading()
    val second = reading()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** The glyph and the title are what the tab draws, so either another is another reading. */
  @Test
  fun anotherGlyphOrTitleIsAnotherReading() {
    assertNotEquals(reading(), reading().copy(icon = Icons.Filled.Close))
    assertNotEquals(reading(), reading().copy(title = "other.ipynb"))
  }

  /** A tab's document is what its dirty dot and its renameable menu rows read. */
  @Test
  fun anotherDocumentIsAnotherReading() {
    assertNotEquals(reading(), reading().copy(document = document))
  }

  /** Every tab state and width the row hands it is part of the value. */
  @Test
  fun anotherTabStateOrWidthIsAnotherReading() {
    assertNotEquals(reading(), reading().copy(active = true))
    assertNotEquals(reading(), reading().copy(closable = false))
    assertNotEquals(reading(), reading().copy(renameable = false))
    assertNotEquals(reading(), reading().copy(width = 120.dp))
    assertNotEquals(reading(), reading().copy(canCloseOthers = false))
    assertNotEquals(reading(), reading().copy(canCloseRight = false))
  }

  private fun reading() = MainAreaTabReading(
    icon = icon,
    title = "notes.ipynb",
    document = null,
    active = false,
    closable = true,
    renameable = true,
    width = 216.dp,
    canCloseOthers = true,
    canCloseRight = true,
  )

  private val icon = Icons.Filled.Terminal
  private val document = FakeTabDocument()

  /** A document that is only what the reading's equality asks of one. */
  private class FakeTabDocument : OpenDocument {
    override val path: String = "notes.ipynb"
    override val openedAs: DocumentOpening = DocumentOpening(path)
    override val dirty = MutableStateFlow(false)
    override fun saveNow(onSaved: () -> Unit) = onSaved()
    override suspend fun saveAndConfirm(): Boolean = true
    override suspend fun writeCopyTo(path: String) = Unit
    override fun discardChanges() = Unit
    override fun reloadFromDisk() = Unit
    override fun sourceOf(cell: Int?): String? = null
    override fun applyEdits(cell: Int?, edits: List<TextEdit>) = Unit
  }
}
