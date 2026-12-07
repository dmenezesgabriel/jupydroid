package com.jupydroid.app.ui.spaces

import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.filterToOne
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.data.fake.FakeInstallScripts
import com.jupydroid.app.data.fake.FakeKernelSpecs
import com.jupydroid.app.data.fake.FakeSpaceEnvironments
import com.jupydroid.app.data.fake.FakeSpaceRepository
import com.jupydroid.app.data.fake.FakeSpaceServers
import com.jupydroid.app.data.fake.FakeSpaceShell
import com.jupydroid.app.data.fake.FakeSpaceSizes
import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.model.MAX_IDLE_SHUTDOWN_MINUTES
import com.jupydroid.app.domain.model.PythonEnvironment
import com.jupydroid.app.domain.model.SpaceConfig
import com.jupydroid.app.domain.model.SpaceSettings
import com.jupydroid.app.domain.model.defaultSpaceConfig
import com.jupydroid.app.domain.port.SpaceEnvironments
import com.jupydroid.app.domain.port.SpaceRepository
import com.jupydroid.app.domain.port.SpaceSizes
import com.jupydroid.app.theme.JupydroidTheme
import com.jupydroid.app.ui.environments.registerLabel
import com.jupydroid.app.ui.environments.registeredLabel
import com.jupydroid.extension.api.RENAME_FIELD_TAG
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Instant

/**
 * The Spaces home: every Space, base first, each named over its id and age, with a bar while an
 * act runs and the port's own refusal when one fails; a Space made and renamed by name, deleted
 * only after asking, base's name and existence locked, and only base open to enter. Every row reads
 * Running or Stopped and offers the one of Run and Stop that applies.
 *
 * What the ViewModel decides - order, one act at a time, re-listing - is `SpacesViewModelTest`'s.
 * This holds what only a composition can: that the rows, the bar and the refusal reach the screen.
 */
@RunWith(AndroidJUnit4::class)
class SpacesHomeScreenTest {
  @get:Rule val compose = createComposeRule()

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
  fun theBarShowsWhileAnActRunsAndGoesWhenItEnds() {
    val gated = GatedSpaceRepository(FakeSpaceRepository())
    val model = show(gated)

    compose.runOnIdle { model.create(THESIS) }

    compose.onNodeWithContentDescription(SPACES_BUSY).assertIsDisplayed()
    gated.release.complete(Unit)
    compose.waitUntil(TIMEOUT_MILLIS) {
      compose.onAllNodesWithContentDescription(SPACES_BUSY).fetchSemanticsNodes().isEmpty()
    }
    compose.onNodeWithText(THESIS).assertIsDisplayed()
  }

  /**
   * A create is a ~14 s image copy, so its bar is determinate: the semantics carry the port's
   * fraction, which is what a flow can now catch that the old record-only create never drew.
   */
  @Test
  fun theBarShowsTheCopysFraction() {
    val copying = CopyingSpaceRepository(FakeSpaceRepository())
    val model = show(copying)

    compose.runOnIdle { model.create(THESIS) }

    compose.onNode(hasProgressBarRangeInfo(ProgressBarRangeInfo(0.5f, 0f..1f))).assertIsDisplayed()
    copying.release.complete(Unit)
    compose.waitUntil(TIMEOUT_MILLIS) { compose.onAllNodesWithText(THESIS).fetchSemanticsNodes().isNotEmpty() }
  }

  /** The port's message verbatim - it names the id at fault, which a generic "failed" would not. */
  @Test
  fun aRefusedActShowsThePortsOwnMessage() {
    val model = show(FakeSpaceRepository())

    compose.runOnIdle { model.delete("space-9") }

    compose.waitUntil(TIMEOUT_MILLIS) {
      compose.onAllNodesWithText("'space-9'", substring = true).fetchSemanticsNodes().isNotEmpty()
    }
    compose.onNodeWithText("'space-9'", substring = true).assertIsDisplayed()
  }

  /** VS Code's rule for its built-in profile: the name is locked, so there is nothing to press. */
  @Test
  fun baseHasNoRenameControlAndAUserSpaceHasOne() {
    show(FakeSpaceRepository(listOf(base, thesis)))

    compose.onAllNodesWithContentDescription("Rename ${BASE_SPACE.name}", substring = true)
      .assertCountEquals(0)
    compose.onNodeWithContentDescription("Rename $THESIS (space-1)").assertIsDisplayed()
  }

  @Test
  fun aSpaceCreatedByNameIsListed() {
    show(FakeSpaceRepository())

    compose.onNodeWithContentDescription(NEW_SPACE).performClick()
    compose.onNodeWithTag(RENAME_FIELD_TAG).performTextInput(THESIS)
    compose.onNodeWithText("Create").performClick()

    compose.waitUntil(TIMEOUT_MILLIS) { compose.onAllNodesWithText(THESIS).fetchSemanticsNodes().isNotEmpty() }
    compose.onNodeWithText("space-1 · ", substring = true).assertIsDisplayed()
  }

  /** Blank after trimming is the one name refused; a duplicate is allowed, the id tells them apart. */
  @Test
  fun aBlankNameCannotBeCreated() {
    show(FakeSpaceRepository())

    compose.onNodeWithContentDescription(NEW_SPACE).performClick()
    compose.onNodeWithText("Create").assertIsNotEnabled()
    compose.onNodeWithTag(RENAME_FIELD_TAG).performTextInput("   ")

    compose.onNodeWithText("Create").assertIsNotEnabled()
  }

  @Test
  fun aRenamedSpaceShowsItsNewName() {
    show(FakeSpaceRepository(listOf(base, thesis)))

    compose.onNodeWithContentDescription("Rename $THESIS (space-1)").performClick()
    compose.onNodeWithTag(RENAME_FIELD_TAG).performTextReplacement("Dissertation")
    compose.onNodeWithText("Rename").performClick()

    compose.waitUntil(TIMEOUT_MILLIS) {
      compose.onAllNodesWithText("Dissertation").fetchSemanticsNodes().isNotEmpty()
    }
    compose.onAllNodesWithText(THESIS).assertCountEquals(0)
  }

  /** One act at a time: while one runs, the controls that would start another are held. */
  @Test
  fun theActControlsAreHeldWhileAnActRuns() {
    val gated = GatedSpaceRepository(FakeSpaceRepository(listOf(base, thesis)))
    val model = show(gated)

    compose.runOnIdle { model.create("Scratch") }

    compose.onNodeWithContentDescription(NEW_SPACE).assertIsNotEnabled()
    compose.onNodeWithContentDescription("Rename $THESIS (space-1)").assertIsNotEnabled()
    compose.onNodeWithContentDescription("Delete $THESIS (space-1)").assertIsNotEnabled()
    gated.release.complete(Unit)
    compose.waitUntil(TIMEOUT_MILLIS) { !model.uiState.value.busy }
    compose.onNodeWithContentDescription(NEW_SPACE).assertIsEnabled()
  }

  /** A Space is entered only running, so each row's Open follows its own Running and no other's. */
  @Test
  fun openIsEnabledExactlyWhileTheRowIsRunning() {
    show(FakeSpaceRepository(listOf(base, thesis)))
    compose.onNodeWithContentDescription(openBase).assertIsNotEnabled()
    compose.onNodeWithContentDescription(openThesis).assertIsNotEnabled()

    compose.onNodeWithContentDescription("Run $THESIS (space-1)").performClick()

    compose.waitUntil(TIMEOUT_MILLIS) { compose.onAllNodesWithText(RUNNING).fetchSemanticsNodes().size == 1 }
    compose.onNodeWithContentDescription(openThesis).assertIsEnabled()
    compose.onNodeWithContentDescription(openBase).assertIsNotEnabled()
  }

  @Test
  fun openingARunningSpaceEntersItById() {
    val servers = FakeSpaceServers()
    runBlocking { servers.run("space-1") }
    val opened = mutableListOf<String>()
    show(FakeSpaceRepository(listOf(base, thesis)), servers, onOpen = { opened += it })

    compose.onNodeWithContentDescription(openThesis).performClick()

    compose.runOnIdle { assertEquals(listOf("space-1"), opened) }
  }

  /** Entering a Space mid-act would leave the act's result unseen, so Open is held with the rest. */
  @Test
  fun openIsHeldWhileAnActRuns() {
    val gated = GatedSpaceRepository(FakeSpaceRepository())
    val servers = FakeSpaceServers()
    runBlocking { servers.run(BASE_SPACE.id) }
    val model = show(gated, servers)

    compose.runOnIdle { model.create(THESIS) }

    compose.onNodeWithContentDescription(openBase).assertIsNotEnabled()
    gated.release.complete(Unit)
    compose.waitUntil(TIMEOUT_MILLIS) { !model.uiState.value.busy }
    compose.onNodeWithContentDescription(openBase).assertIsEnabled()
  }

  /** The port refuses to delete base; the screen does not offer it, as VS Code does not. */
  @Test
  fun baseHasNoDeleteControlAndAUserSpaceHasOne() {
    show(FakeSpaceRepository(listOf(base, thesis)))

    compose.onAllNodesWithContentDescription("Delete ${BASE_SPACE.name}", substring = true)
      .assertCountEquals(0)
    compose.onNodeWithContentDescription("Delete $THESIS (space-1)").assertIsDisplayed()
  }

  /** The question names the id as well, so two Spaces called Thesis cannot be confused in it. */
  @Test
  fun cancellingADeleteKeepsTheSpace() {
    val repository = FakeSpaceRepository(listOf(base, thesis))
    show(repository)

    compose.onNodeWithContentDescription("Delete $THESIS (space-1)").performClick()
    compose.onNodeWithText("Are you sure you want to permanently delete: $THESIS (space-1)?").assertIsDisplayed()
    compose.onNodeWithText("Cancel").performClick()

    compose.onNodeWithText(THESIS).assertIsDisplayed()
    assertEquals(listOf(BASE_SPACE.id, "space-1"), runBlocking { repository.spaces() }.map { it.id })
  }

  @Test
  fun aConfirmedDeleteShowsProgressThenRemovesTheRow() {
    val gated = GatedSpaceRepository(FakeSpaceRepository(listOf(base, thesis)))
    show(gated)

    compose.onNodeWithContentDescription("Delete $THESIS (space-1)").performClick()
    confirmDelete()

    compose.onNodeWithContentDescription(SPACES_BUSY).assertIsDisplayed()
    gated.release.complete(Unit)
    compose.waitUntil(TIMEOUT_MILLIS) { compose.onAllNodesWithText(THESIS).fetchSemanticsNodes().isEmpty() }
    compose.onNodeWithText(BASE_SPACE.name).assertIsDisplayed()
  }

  @Test
  fun everyRowReadsStoppedOnAColdStart() {
    show(FakeSpaceRepository(listOf(base, thesis)))

    compose.onAllNodesWithText(STOPPED).assertCountEquals(2)
    compose.onNodeWithContentDescription(runBase).assertIsDisplayed()
    compose.onNodeWithContentDescription("Run $THESIS (space-1)").assertIsDisplayed()
  }

  @Test
  fun runFlipsTheRowToRunningAndOffersStop() {
    show(FakeSpaceRepository(listOf(base, thesis)))

    compose.onNodeWithContentDescription(runBase).performClick()

    compose.waitUntil(TIMEOUT_MILLIS) { compose.onAllNodesWithText(RUNNING).fetchSemanticsNodes().size == 1 }
    compose.onNodeWithContentDescription(stopBase).assertIsDisplayed()
    compose.onNodeWithContentDescription("Run $THESIS (space-1)").assertIsDisplayed()
  }

  @Test
  fun stopFlipsTheRowBackToStopped() {
    val servers = FakeSpaceServers()
    runBlocking { servers.run(BASE_SPACE.id) }
    show(FakeSpaceRepository(), servers)

    compose.onNodeWithContentDescription(stopBase).performClick()

    compose.waitUntil(TIMEOUT_MILLIS) { compose.onAllNodesWithText(STOPPED).fetchSemanticsNodes().size == 1 }
    compose.onNodeWithContentDescription(runBase).assertIsDisplayed()
  }

  /** Run is an act like the rest, and a server takes seconds to boot - so it is held with them. */
  @Test
  fun runIsHeldWhileAnActRuns() {
    val gated = GatedSpaceRepository(FakeSpaceRepository())
    val model = show(gated)

    compose.runOnIdle { model.create(THESIS) }

    compose.onNodeWithContentDescription(runBase).assertIsNotEnabled()
    gated.release.complete(Unit)
    compose.waitUntil(TIMEOUT_MILLIS) { !model.uiState.value.busy }
    compose.onNodeWithContentDescription(runBase).assertIsEnabled()
  }

  /**
   * Settings is the mirror of Open: offered only while the row is stopped, base included, since
   * nothing is applied to a running process.
   */
  @Test
  fun settingsIsEnabledExactlyWhileTheRowIsStopped() {
    val servers = FakeSpaceServers()
    runBlocking { servers.run(BASE_SPACE.id) }
    show(FakeSpaceRepository(listOf(base, thesis)), servers)

    compose.onNodeWithContentDescription(settingsBase).assertIsNotEnabled()
    compose.onNodeWithContentDescription(settingsThesis).assertIsEnabled()
  }

  @Test
  fun theSettingsDialogShowsTheStoredIdleShutdownAndSavesTheNewOne() {
    val repository = FakeSpaceRepository(listOf(base, thesis.copy(settings = SpaceSettings(idleShutdownMinutes = 7))))
    show(repository)

    compose.onNodeWithContentDescription(settingsThesis).performClick()
    compose.onNodeWithTag(IDLE_SHUTDOWN_FIELD_TAG).assertTextContains("7")
    compose.onNodeWithTag(IDLE_SHUTDOWN_FIELD_TAG).performTextReplacement("2")
    compose.onNodeWithText(SAVE_SETTINGS).performClick()

    compose.waitUntil(TIMEOUT_MILLIS) {
      runBlocking { repository.spaces().last().settings.idleShutdownMinutes == 2 }
    }
  }

  /** Opening Settings reads that Space's own environments, so the dialog lists what is on its disk. */
  @Test
  fun theSettingsDialogListsTheSpacesEnvironments() {
    val environments = FakeSpaceEnvironments(mapOf("space-1" to listOf(PythonEnvironment("envs/stats", true))))
    show(FakeSpaceRepository(listOf(base, thesis)), environments = environments)

    compose.onNodeWithContentDescription(settingsThesis).performClick()

    compose.waitUntil(TIMEOUT_MILLIS) { compose.onAllNodesWithText("envs/stats").fetchSemanticsNodes().isNotEmpty() }
  }

  /** Register acts from inside Settings, and the dialog shows the environment as the disk now has it. */
  @Test
  fun registerInSettingsShowsTheEnvironmentRegistered() {
    val environments = FakeSpaceEnvironments(mapOf("space-1" to listOf(PythonEnvironment("envs/stats", true))))
    show(FakeSpaceRepository(listOf(base, thesis)), environments = environments)
    compose.onNodeWithContentDescription(settingsThesis).performClick()
    compose.waitUntil(TIMEOUT_MILLIS) {
      compose.onAllNodesWithContentDescription(registerLabel("envs/stats")).fetchSemanticsNodes().isNotEmpty()
    }

    // Below the dialog's fold since the Default kernel field: a click on an unscrolled node lands nowhere.
    compose.onNodeWithContentDescription(registerLabel("envs/stats")).performScrollTo().performClick()

    compose.waitUntil(TIMEOUT_MILLIS) {
      compose.onAllNodesWithText(registeredLabel("stats")).fetchSemanticsNodes().isNotEmpty()
    }
  }

  /** What the port would refuse cannot be saved: past a day, below zero, or not a number at all. */
  @Test
  fun anIdleShutdownOutsideTheRangeCannotBeSaved() {
    show(FakeSpaceRepository(listOf(base, thesis)))
    compose.onNodeWithContentDescription(settingsThesis).performClick()

    listOf("${MAX_IDLE_SHUTDOWN_MINUTES + 1}", "-1", "", "two").forEach { typed ->
      compose.onNodeWithTag(IDLE_SHUTDOWN_FIELD_TAG).performTextReplacement(typed)
      compose.onNodeWithText(SAVE_SETTINGS).assertIsNotEnabled()
    }
    compose.onNodeWithTag(IDLE_SHUTDOWN_FIELD_TAG).performTextReplacement("0")
    compose.onNodeWithText(SAVE_SETTINGS).assertIsEnabled()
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

  /** The dialog's button, not its title - both say "Delete" (`ExplorerScreenTest.confirmDelete`). */
  private fun confirmDelete() = compose.onAllNodesWithText("Delete").filterToOne(hasClickAction()).performClick()

  /**
   * Every id this screen can draw weighs [SIZE_BYTES]: base, Thesis, and the id a create mints from
   * them - a refused read would put a message on the screen no test here is about.
   */
  private fun show(
    repository: SpaceRepository,
    servers: FakeSpaceServers = FakeSpaceServers(),
    onOpen: (String) -> Unit = {},
    environments: SpaceEnvironments =
      FakeSpaceEnvironments(mapOf(BASE_SPACE.id to emptyList(), thesis.id to emptyList())),
    sizes: SpaceSizes = DEFAULT_SIZES,
  ): SpacesViewModel {
    val model = SpacesViewModel(repository, servers, environments, FakeKernelSpecs(), sizes)
    compose.setContent {
      JupydroidTheme {
        SpacesHomeScreen(
          repository,
          servers,
          environments,
          FakeKernelSpecs(),
          spaceSizes = sizes,
          spaceShell = FakeSpaceShell(),
          installScripts = FakeInstallScripts(),
          onOpen = onOpen,
          viewModel = model,
        )
      }
    }
    compose.waitUntil(TIMEOUT_MILLIS) { model.uiState.value.spaces.isNotEmpty() }
    return model
  }

  /** The panel's state in one link, so a test reads a property instead of a chain of three. */
  private fun panelOf(model: SpacesViewModel): SpacesPanelState {
    val ui = model.uiState
    return ui.value
  }

  private companion object {
    const val THESIS = "Thesis"

    /** What every row this screen draws was read to weigh - one gibibyte, the broadest unit it shows. */
    const val SIZE_BYTES = 1L shl 30
    const val SIZE_TEXT = "1.0 GB"

    /** The id a create from base and Thesis mints (`nextSpaceId`). */
    const val CREATED_ID = "space-2"
    val openBase = "Open ${BASE_SPACE.name} (${BASE_SPACE.id})"
    val openThesis = "Open $THESIS (space-1)"
    val runBase = "Run ${BASE_SPACE.name} (${BASE_SPACE.id})"
    val stopBase = "Stop ${BASE_SPACE.name} (${BASE_SPACE.id})"
    val settingsBase = "Settings ${BASE_SPACE.name} (${BASE_SPACE.id})"
    val settingsThesis = "Settings $THESIS (space-1)"
    const val TIMEOUT_MILLIS = 5_000L
    val base: SpaceConfig = defaultSpaceConfig(BASE_SPACE.id, Instant.EPOCH)
    val thesis = SpaceConfig(id = "space-1", name = THESIS, created = Instant.EPOCH)

    /** Every id this screen can draw, all weighing [SIZE_BYTES]. */
    val DEFAULT_SIZES = FakeSpaceSizes(
      mapOf(BASE_SPACE.id to SIZE_BYTES, thesis.id to SIZE_BYTES, CREATED_ID to SIZE_BYTES),
    )
  }
}

/** Holds every `create` and `delete` until [release] completes, so a test can look at the home mid-act. */
private class GatedSpaceRepository(private val fake: SpaceRepository) : SpaceRepository by fake {
  val release = CompletableDeferred<Unit>()

  override suspend fun create(name: String, onProgress: suspend (Float) -> Unit): SpaceConfig {
    release.await()
    return fake.create(name, onProgress)
  }

  override suspend fun delete(id: String) {
    release.await()
    fake.delete(id)
  }
}

/** Reports a half-done copy, then holds until [release] - a create caught mid-copy. */
private class CopyingSpaceRepository(private val fake: SpaceRepository) : SpaceRepository by fake {
  val release = CompletableDeferred<Unit>()

  override suspend fun create(name: String, onProgress: suspend (Float) -> Unit): SpaceConfig {
    onProgress(0.5f)
    release.await()
    return fake.create(name, onProgress)
  }
}

/** A read that lands only when [release] completes, so a test can look at a row before its figure does. */
private class HeldSpaceSizes(private val bytes: Long = 1L shl 30) : SpaceSizes {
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
