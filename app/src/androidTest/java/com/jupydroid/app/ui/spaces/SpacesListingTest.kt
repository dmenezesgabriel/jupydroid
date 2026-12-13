package com.jupydroid.app.ui.spaces

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.data.fake.FakeSpaceEnvironments
import com.jupydroid.app.data.fake.FakeSpaceRepository
import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.model.PythonEnvironment
import com.jupydroid.app.domain.model.SpaceSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * A row of the Spaces home: its name, id, age, size and state, in that order, and a
 * row drawn before its figure has landed.
 */
@RunWith(AndroidJUnit4::class)
class SpacesListingTest : SpacesHomeFixture() {
  @Test
  fun theBaseSpaceIsListedWithItsIdUnderItsName() {
    show(FakeSpaceRepository())

    compose.onNodeWithText("Spaces").assertIsDisplayed()
    compose.onNodeWithText(BASE_SPACE.name).assertIsDisplayed()
    compose.onNodeWithText("${BASE_SPACE.id} · ", substring = true).assertIsDisplayed()
  }

  /** The figure lands on the id's own line, after the age, so the row keeps its three lines. */
  @Test
  fun theRowsIdLineCarriesTheSizeItWasRead() {
    show(FakeSpaceRepository())

    val idAndAge = compose.onNodeWithText("${BASE_SPACE.id} · ", substring = true)

    idAndAge.assertTextContains(SIZE_TEXT, substring = true)
  }

  /** What a screen reader gets from a row: its name, its id, age and size, and its state last. */
  @Test
  fun theRowAnnouncesItsSizeBetweenItsIdAndItsState() {
    show(FakeSpaceRepository())

    val row = compose.onNodeWithText(BASE_SPACE.name)
    val node = row.fetchSemanticsNode()
    val texts = node.config[SemanticsProperties.Text].map { it.text }

    assertEquals(3, texts.size)
    assertTrue("the id line carries the size, was $texts", texts[1].endsWith(" · $SIZE_TEXT"))
    assertEquals(STOPPED, texts[2])
  }

  /** The row is usable before its figure lands: drawn with its id and age, no bar, no act held. */
  @Test
  fun aRowIsDrawnBeforeItsSizeLandsAndThePanelIsNotHeld() {
    val held = HeldSpaceSizes()
    val model = show(FakeSpaceRepository(), sizes = held)

    val idAndAge = compose.onNodeWithText("${BASE_SPACE.id} · ", substring = true)
    val sized = compose.onAllNodesWithText(SIZE_TEXT, substring = true)
    val busy = compose.onAllNodesWithContentDescription(SPACES_BUSY)

    idAndAge.assertIsDisplayed()
    sized.assertCountEquals(0)
    busy.assertCountEquals(0)
    assertFalse(panelOf(model).busy)

    held.release()
    compose.waitUntil(TIMEOUT_MILLIS) {
      val landed = compose.onAllNodesWithText(SIZE_TEXT, substring = true)
      val nodes = landed.fetchSemanticsNodes()
      nodes.isNotEmpty()
    }
  }

  /** Below base, in the port's order - the home draws what it is handed and re-sorts nothing. */
  @Test
  fun aUserSpaceIsListedBelowBase() {
    show(FakeSpaceRepository(listOf(thesis, base)))

    val baseTop = compose.onNodeWithText(BASE_SPACE.name).fetchSemanticsNode().boundsInRoot.top
    val thesisTop = compose.onNodeWithText(THESIS).fetchSemanticsNode().boundsInRoot.top
    assertTrue("base at $baseTop should be above Thesis at $thesisTop", baseTop < thesisTop)
    compose.onNodeWithText("space-1 · ", substring = true).assertIsDisplayed()
  }

  @Test
  fun everyRowReadsStoppedOnAColdStart() {
    show(FakeSpaceRepository(listOf(base, thesis)))

    compose.onAllNodesWithText(STOPPED).assertCountEquals(2)
    compose.onNodeWithContentDescription(runBase).assertIsDisplayed()
    compose.onNodeWithContentDescription("Run $THESIS (space-1)").assertIsDisplayed()
  }

  /** A default that fell back says why on the row, so the person learns it before a notebook does. */
  @Test
  fun aDefaultKernelThatFellBackSaysWhyOnItsRow() {
    val gone = PythonEnvironment("envs/stats", hasIpykernel = false, registeredAs = "stats", isMissing = true)
    show(
      FakeSpaceRepository(listOf(base, thesis.copy(settings = SpaceSettings(defaultKernel = "stats")))),
      environments = FakeSpaceEnvironments(mapOf(BASE_SPACE.id to emptyList(), thesis.id to listOf(gone))),
    )

    compose.onNodeWithText("its environment ~/envs/stats is gone", substring = true).assertIsDisplayed()
  }
}
