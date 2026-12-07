@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.spaces

import com.jupydroid.app.MainDispatcherRule
import com.jupydroid.app.data.fake.FakeKernelSpecs
import com.jupydroid.app.data.fake.FakeSpaceEnvironments
import com.jupydroid.app.data.fake.FakeSpaceRepository
import com.jupydroid.app.data.fake.FakeSpaceServers
import com.jupydroid.app.data.fake.FakeSpaceSizes
import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.model.SpaceConfig
import com.jupydroid.app.domain.model.defaultSpaceConfig
import com.jupydroid.app.domain.port.SpaceSizes
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.time.Instant

/**
 * How the home weighs what it lists: each Space read once when its row appears, and the one an act
 * touched read again - an act is the moment that Space's tree may have moved.
 *
 * A size is a reading, never state: nothing here survives a relaunch, and a refusal is the port's
 * own words on the row's screen rather than a figure the panel invented.
 */
class SpacesViewModelSizeTest {
  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  private val thesis = SpaceConfig(id = "space-1", name = "Thesis", created = Instant.EPOCH)
  private val repository = FakeSpaceRepository(listOf(base, thesis))

  private fun viewModelWeighing(sizes: SpaceSizes) = SpacesViewModel(
    repository,
    FakeSpaceServers(),
    FakeSpaceEnvironments(mapOf(BASE_SPACE.id to emptyList(), thesis.id to emptyList())),
    FakeKernelSpecs(),
    sizes,
  )

  /** Both rows, once each, with nothing refusing: the reading a cold launch does. */
  @Test
  fun everyListedSpaceIsWeighedOnce() = runTest {
    val sizes = ReadCountingSpaceSizes(FIGURES)

    val model = viewModelWeighing(sizes)
    advanceUntilIdle()

    assertEquals(listOf(BASE_SPACE.id, thesis.id), sizes.reads)
    assertEquals(mapOf(BASE_SPACE.id to BASE_BYTES, thesis.id to THESIS_BYTES), panelOf(model).sizeBytes)
    assertNull(panelOf(model).failure)
  }

  /**
   * A reading is background work, so the rows are drawn and usable while it runs: no figure yet, no
   * bar, and no act held.
   */
  @Test
  fun aWeighingNeverHoldsThePanel() = runTest {
    val held = HeldSpaceSizes()
    val model = viewModelWeighing(held)
    advanceUntilIdle()

    assertFalse("a reading must not hold the rows", panelOf(model).busy)
    assertEquals(mapOf<String, Long>(), panelOf(model).sizeBytes)

    held.release()
    advanceUntilIdle()

    assertEquals(mapOf(BASE_SPACE.id to HELD_BYTES, thesis.id to HELD_BYTES), panelOf(model).sizeBytes)
  }

  /** An act is the moment the tree may have moved, so that Space is read again - and only it. */
  @Test
  fun anActOnOneSpaceWeighsOnlyThatOneAgain() = runTest {
    val sizes = ReadCountingSpaceSizes(FIGURES)
    val model = viewModelWeighing(sizes)
    advanceUntilIdle()

    model.rename(thesis.id, "Dissertation")
    advanceUntilIdle()

    assertEquals(listOf(BASE_SPACE.id, thesis.id, thesis.id), sizes.reads)
  }

  /** A Space made while the panel is open is listed unwatched, so the relist after the create reads it. */
  @Test
  fun aSpaceJustCreatedIsWeighedToo() = runTest {
    val sizes = ReadCountingSpaceSizes(FIGURES)
    val model = viewModelWeighing(sizes)
    advanceUntilIdle()

    model.create("Scratch")
    advanceUntilIdle()

    assertEquals(listOf(BASE_SPACE.id, thesis.id, CREATED_ID), sizes.reads)
  }

  /** The port's message names the id at fault; the row keeps no figure rather than a made-up zero. */
  @Test
  fun aRefusedReadIsSaidOnScreenAndLeavesTheRowWithoutAFigure() = runTest {
    val model = viewModelWeighing(FakeSpaceSizes(mapOf(BASE_SPACE.id to BASE_BYTES)))
    advanceUntilIdle()

    assertEquals(mapOf(BASE_SPACE.id to BASE_BYTES), panelOf(model).sizeBytes)
    val failure = panelOf(model).failure
    assertTrue("must name '${thesis.id}', was '$failure'", failure != null && failure.contains(thesis.id))
  }

  /** A row that is gone has no figure to carry, so the panel stops holding one. */
  @Test
  fun aDeletedSpacesReadingGoesWithIt() = runTest {
    val model = viewModelWeighing(ReadCountingSpaceSizes(FIGURES))
    advanceUntilIdle()

    model.delete(thesis.id)
    advanceUntilIdle()

    assertEquals(mapOf(BASE_SPACE.id to BASE_BYTES), panelOf(model).sizeBytes)
  }

  /**
   * A refused read is the one thing the panel retries when it is shown again: the row holding no
   * figure is asked once more, and the row that already read its tree is not asked again.
   */
  @Test
  fun aRefusedRowIsWeighedAgainWhenTheHomeIsShown() = runTest {
    val sizes = RefusingUntilAllowedSpaceSizes(
      bytesBySpace = mapOf(BASE_SPACE.id to BASE_BYTES, thesis.id to THESIS_BYTES),
      refusedIds = setOf(thesis.id),
    )
    val model = viewModelWeighing(sizes)
    advanceUntilIdle()

    assertEquals(listOf(BASE_SPACE.id, thesis.id), sizes.reads)
    assertEquals(mapOf(BASE_SPACE.id to BASE_BYTES), panelOf(model).sizeBytes)

    sizes.allow(thesis.id)
    model.weighUnread()
    advanceUntilIdle()

    assertEquals(listOf(BASE_SPACE.id, thesis.id, thesis.id), sizes.reads)
    assertEquals(mapOf(BASE_SPACE.id to BASE_BYTES, thesis.id to THESIS_BYTES), panelOf(model).sizeBytes)
  }

  /** A return from a Space asks nothing when every row already holds a figure. */
  @Test
  fun showingTheHomeAgainAsksNothingForARowThatHoldsAFigure() = runTest {
    val sizes = ReadCountingSpaceSizes(FIGURES)
    val model = viewModelWeighing(sizes)
    advanceUntilIdle()

    model.weighUnread()
    advanceUntilIdle()

    assertEquals(listOf(BASE_SPACE.id, thesis.id), sizes.reads)
  }

  /** The panel's state in one link, so a test reads a property instead of a chain of three. */
  private fun panelOf(model: SpacesViewModel): SpacesPanelState {
    val ui = model.uiState
    return ui.value
  }

  private companion object {
    const val BASE_BYTES = 1L shl 30
    const val THESIS_BYTES = 4_000_000L
    const val HELD_BYTES = 2_000_000L
    const val CREATED_ID = "space-2"

    /** What the fake weighs: the two Spaces a listing holds, and the id a create from them mints. */
    val FIGURES = mapOf(BASE_SPACE.id to BASE_BYTES, "space-1" to THESIS_BYTES, CREATED_ID to 0L)
    val base: SpaceConfig = defaultSpaceConfig(BASE_SPACE.id, Instant.EPOCH)
  }
}

/** Counts the readings asked for, in order, and answers them through [FakeSpaceSizes]' own rule. */
private class ReadCountingSpaceSizes(figures: Map<String, Long>) : SpaceSizes {
  private val weighed = FakeSpaceSizes(figures)
  val reads: MutableList<String> = mutableListOf()

  override suspend fun bytesOf(spaceId: String): Long {
    reads += spaceId
    return weighed.bytesOf(spaceId)
  }
}

/**
 * Refuses every id in [refusedIds] until [allow] lifts it, counting each ask - a read refused at
 * launch that the next showing of the home retries.
 */
private class RefusingUntilAllowedSpaceSizes(private val bytesBySpace: Map<String, Long>, refusedIds: Set<String>) :
  SpaceSizes {
  private var refused: Set<String> = refusedIds
  val reads: MutableList<String> = mutableListOf()

  override suspend fun bytesOf(spaceId: String): Long {
    reads += spaceId
    require(spaceId !in refused) { "no Space with id '$spaceId'; expected one the disk can read" }
    return requireNotNull(bytesBySpace[spaceId]) {
      "no Space with id '$spaceId'; expected one of ${bytesBySpace.keys}"
    }
  }

  /** Stops refusing [spaceId], so the next ask answers as the disk now does. */
  fun allow(spaceId: String) {
    refused = refused - spaceId
  }
}

/** A read that lands only when [release] completes, so a test can look at the panel mid-walk. */
private class HeldSpaceSizes(private val bytes: Long = 2_000_000L) : SpaceSizes {
  private val gate = CompletableDeferred<Unit>()

  /** Lets every held read land - the moment a test stopped looking at the row without a figure. */
  fun release() {
    gate.complete(Unit)
  }

  override suspend fun bytesOf(spaceId: String): Long {
    gate.await()
    return bytes
  }
}
