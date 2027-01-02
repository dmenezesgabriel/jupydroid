package com.jupydroid.app.ui.shell

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.runtime.mutableStateListOf
import androidx.navigation3.runtime.NavKey
import com.jupydroid.app.Editor
import com.jupydroid.app.OpenDocuments
import com.jupydroid.app.Terminal
import com.jupydroid.extension.api.DocumentContribution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * What one tab strip draws is one value when the same strip is read twice.
 *
 * [MainAreaTabStrip] took sixteen parameters - seven readings and nine acts - and the readings
 * travel as [MainAreaTabStripReading] while the acts travel as [MainAreaTabStripAsks] (ADR-0245,
 * ADR-0246).
 *
 * ```
 * MainAreaTabStrip(reading = MainAreaTabStripReading(tabs = …, …), asks = …)
 * ```
 */
class MainAreaTabStripReadingTest {
  @Test
  fun theSameReadingTwiceIsOneValue() {
    val first = reading()
    val second = reading()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /** The stack and the open tabs are what the strip reads to draw and activate them. */
  @Test
  fun anotherStackOrTabOrderIsAnotherReading() {
    assertNotEquals(reading(), reading().copy(backStack = mutableStateListOf(Editor("other.ipynb"))))
    assertNotEquals(reading(), reading().copy(tabs = listOf(Terminal("1"))))
  }

  /** The open-document registry and the two live title maps are read for every tab's label. */
  @Test
  fun anotherDocumentRegistryOrLiveLabelIsAnotherReading() {
    assertNotEquals(reading(), reading().copy(openDocuments = OpenDocuments()))
    assertNotEquals(reading(), reading().copy(liveDocumentPaths = mapOf<NavKey, String>()))
    assertNotEquals(reading(), reading().copy(liveTabTitles = mapOf(Editor("notes.ipynb") to "Live")))
  }

  /** The width fact and the contributed tabs are the strip's remaining readings. */
  @Test
  fun anotherPaneCountOrContributionListIsAnotherReading() {
    assertNotEquals(reading(), reading().copy(twoPane = false))
    assertNotEquals(reading(), reading().copy(documentContributions = emptyList()))
  }

  private fun reading() = MainAreaTabStripReading(
    backStack = backStack,
    openDocuments = openDocuments,
    liveDocumentPaths = liveDocumentPaths,
    liveTabTitles = liveTabTitles,
    tabs = tabs,
    twoPane = true,
    documentContributions = listOf(contribution),
  )

  private val backStack = mutableStateListOf<NavKey>(Editor("notes.ipynb"))
  private val openDocuments = OpenDocuments()
  private val liveDocumentPaths: Map<NavKey, String> = mapOf(Editor("notes.ipynb") to "notes.ipynb")
  private val liveTabTitles: Map<NavKey, String> = emptyMap()
  private val tabs: List<NavKey> = listOf(Editor("notes.ipynb"))
  private val contribution = DocumentContribution("test.chat", ".chat", Icons.Filled.AccountTree) { _, _ -> }
}
