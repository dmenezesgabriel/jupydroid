package com.jupydroid.app

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.jupydroid.app.data.disk.DiskNotebookRepository
import com.jupydroid.app.data.disk.DiskWorkspaceFiles
import com.jupydroid.app.data.disk.DiskWorkspaceRepository
import com.jupydroid.app.data.fake.FakeInstallScripts
import com.jupydroid.app.data.fake.FakeKernelSpecs
import com.jupydroid.app.data.fake.FakeLauncherSettingsRepository
import com.jupydroid.app.data.fake.FakeSpaceEnvironments
import com.jupydroid.app.data.fake.FakeSpaceRepository
import com.jupydroid.app.data.fake.FakeSpaceServers
import com.jupydroid.app.data.fake.FakeSpaceShell
import com.jupydroid.app.data.fake.FakeSpaceSizes
import com.jupydroid.app.di.AppContainer
import com.jupydroid.app.di.AppProcessWiring
import com.jupydroid.app.di.AppRuntimePorts
import com.jupydroid.app.di.AppSettingsPorts
import com.jupydroid.app.di.EnteredExecutionPorts
import com.jupydroid.app.di.EnteredSpacePorts
import com.jupydroid.app.di.EnteredWorkspacePorts
import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.model.LauncherSettings
import com.jupydroid.app.domain.model.SpaceConfig
import com.jupydroid.app.domain.model.defaultSpaceConfig
import com.jupydroid.app.domain.model.spaceWithId
import com.jupydroid.app.ui.spaces.IDLE_SHUTDOWN_FIELD_TAG
import com.jupydroid.app.ui.spaces.SPACE_HARNESSES_TAG
import com.jupydroid.extensions.ai.AiExtension
import com.jupydroid.extensions.ai.data.fake.FakeAgentChat
import com.jupydroid.extensions.ai.data.fake.FakeChatFiles
import com.jupydroid.extensions.ai.data.fake.FakeQueuedQuestionsStore
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.time.Instant

/**
 * The Chat's no-harness pointer across the real navigation: a running Space with no harness asks
 * before its running kernels and terminals are stopped, Cancel keeps it running in Chat, and
 * "Stop and open Settings" lands on that Space's Settings at Harnesses; a stopped Space skips the
 * question.
 */
@RunWith(AndroidJUnit4::class)
class ChatNoHarnessNavigationTest {
  @get:Rule val compose = createComposeRule()

  @get:Rule val temp = TemporaryFolder()

  private val servers = FakeSpaceServers()

  @Test
  fun aRunningSpaceAsksBeforeStoppingAndCancelStaysInChat() {
    startApp()
    openNoHarnessChat()

    tapText(OPEN_SPACE_SETTINGS)

    compose.waitUntil(TIMEOUT_MILLIS) { hasTextNode(STOP_TITLE) }
    assertShown(STOP_TITLE)
    assertShown(STOP_BODY)
    assertShown(STOP_CONFIRM)
    assertAbsentByTag(SPACE_HARNESSES_TAG)
    val running = servers.running
    assertTrue("$SCRATCH_ID stopped before the question was answered", SCRATCH_ID in running.value)

    tapText(CANCEL)

    assertAbsentByText(STOP_TITLE)
    assertShown(NO_HARNESS_TITLE)
    assertAbsentByTag(SPACE_HARNESSES_TAG)
    val runningAfter = servers.running
    assertTrue("$SCRATCH_ID stopped on Cancel", SCRATCH_ID in runningAfter.value)
  }

  @Test
  fun confirmingStopsTheRunningSpaceAndOpensSettingsAtHarnesses() {
    startApp()
    openNoHarnessChat()

    tapText(OPEN_SPACE_SETTINGS)
    compose.waitUntil(TIMEOUT_MILLIS) { hasTextNode(STOP_TITLE) }
    assertShown(STOP_TITLE)
    tapText(STOP_CONFIRM)

    compose.waitUntil(TIMEOUT_MILLIS) { hasTagNode(SPACE_HARNESSES_TAG) }
    val running = servers.running
    assertFalse("$SCRATCH_ID is still running after confirming", SCRATCH_ID in running.value)
    assertHarnessesOnScreen()
  }

  @Test
  fun aStoppedSpaceSkipsTheStopQuestion() {
    startApp()
    openNoHarnessChat()
    runBlocking { servers.stop(SCRATCH_ID) }

    tapText(OPEN_SPACE_SETTINGS)

    compose.waitUntil(TIMEOUT_MILLIS) { hasTagNode(SPACE_HARNESSES_TAG) }
    assertAbsentByText(STOP_TITLE)
    val running = servers.running
    assertFalse("$SCRATCH_ID is running after entering its Settings", SCRATCH_ID in running.value)
    assertHarnessesOnScreen()
  }

  private fun openNoHarnessChat() {
    compose.enterSpace(SCRATCH_NAME, SCRATCH_ID)
    val chat = compose.onNodeWithContentDescription("Chat")
    chat.performClick()
    compose.waitUntil(TIMEOUT_MILLIS) { hasTextNode("untitled") }
    tapText("untitled")
    compose.waitUntil(TIMEOUT_MILLIS) { hasTextNode(NO_HARNESS_TITLE) }
    assertShown(OPEN_SPACE_SETTINGS)
  }

  private fun assertHarnessesOnScreen() {
    compose.waitUntil(TIMEOUT_MILLIS) { harnessesFitInsideRoot() }
    val harnessNode = compose.onNodeWithTag(SPACE_HARNESSES_TAG)
    val harness = harnessNode.fetchSemanticsNode()
    val harnessBounds = harness.boundsInRoot
    val rootBounds = allRootBounds()
    assertTrue("Harnesses $harnessBounds is outside every root $rootBounds", fitsInside(harnessBounds, rootBounds))
    assertShown("OpenCode")
    // The dialog opened scrolled to Harnesses, not at its top where the first field lives.
    harnessNode.assertIsDisplayed()
    val idleNode = compose.onNodeWithTag(IDLE_SHUTDOWN_FIELD_TAG)
    idleNode.assertIsNotDisplayed()
  }

  private fun harnessesFitInsideRoot(): Boolean {
    val harnessNodes = compose.onAllNodesWithTag(SPACE_HARNESSES_TAG)
    val nodes = harnessNodes.fetchSemanticsNodes()
    if (nodes.isEmpty()) return false
    val roots = allRootBounds()
    return nodes.all { fitsInside(it.boundsInRoot, roots) }
  }

  private fun allRootBounds(): List<Rect> {
    val rootNodes = compose.onAllNodes(isRoot())
    val nodes = rootNodes.fetchSemanticsNodes()
    return nodes.map { it.boundsInRoot }
  }

  private fun fitsInside(node: Rect, roots: List<Rect>): Boolean = roots.any { root ->
    node.left >= root.left &&
      node.right <= root.right &&
      node.top >= root.top &&
      node.bottom <= root.bottom
  }

  private fun startApp() {
    val container = container()
    compose.startAppAt(DpSize(1280.dp, 800.dp)) {
      MainNavigation(
        appContainer = container,
        twoPane = true,
      )
    }
  }

  private fun container(): AppContainer {
    val base = defaultSpaceConfig(BASE_SPACE.id, Instant.EPOCH)
    val spaces = listOf(base, scratch)
    return AppContainer(
      runtime = runtimePorts(spaces),
      settings = AppSettingsPorts(
        launcherSettings = FakeLauncherSettingsRepository(LauncherSettings(launcherSeen = true)),
      ),
      wiring = AppProcessWiring(
        enteredSpacePorts = { _, _ -> enteredSpacePorts() },
        extensions = listOf(chatExtension()),
      ),
    )
  }

  private fun runtimePorts(spaces: List<SpaceConfig>): AppRuntimePorts = AppRuntimePorts(
    spaceRepository = FakeSpaceRepository(spaces),
    spaceServers = servers,
    spaceEnvironments = FakeSpaceEnvironments(mapOf(BASE_SPACE.id to emptyList(), SCRATCH_ID to emptyList())),
    stoppedSpaceKernelSpecs = FakeKernelSpecs(),
    spaceSizes = FakeSpaceSizes(mapOf(BASE_SPACE.id to 0L, SCRATCH_ID to 0L)),
    spaceShell = FakeSpaceShell(),
    installScripts = FakeInstallScripts(),
  )

  private fun enteredSpacePorts(): EnteredSpacePorts = EnteredSpacePorts(
    workspace = EnteredWorkspacePorts(
      notebookRepository = DiskNotebookRepository(temp.root),
      workspaceRepository = DiskWorkspaceRepository(temp.root),
      workspaceFiles = DiskWorkspaceFiles(temp.root),
    ),
    execution = EnteredExecutionPorts(space = spaceWithId(SCRATCH_ID)),
  )

  private fun chatExtension(): AiExtension = AiExtension(
    chatFor = { _, _, _ -> FakeAgentChat(personas = emptyList()) },
    chatFilesFor = { FakeChatFiles(listOf(CHAT_NAME)) },
    queuesFor = { FakeQueuedQuestionsStore() },
  )

  private fun hasTextNode(text: String): Boolean {
    val nodes = compose.onAllNodesWithText(text)
    val listed = nodes.fetchSemanticsNodes()
    return listed.isNotEmpty()
  }

  private fun hasTagNode(tag: String): Boolean {
    val nodes = compose.onAllNodesWithTag(tag)
    val listed = nodes.fetchSemanticsNodes()
    return listed.isNotEmpty()
  }

  private fun assertShown(text: String) {
    val node = compose.onNodeWithText(text)
    node.assertIsDisplayed()
  }

  private fun assertAbsentByText(text: String) {
    val node = compose.onNodeWithText(text)
    node.assertDoesNotExist()
  }

  private fun assertAbsentByTag(tag: String) {
    val node = compose.onNodeWithTag(tag)
    node.assertDoesNotExist()
  }

  private fun tapText(text: String) {
    val node = compose.onNodeWithText(text)
    node.performClick()
  }

  private companion object {
    const val SCRATCH_ID = "space-1"
    const val SCRATCH_NAME = "Scratch"
    const val CHAT_NAME = "untitled.chat"
    const val TIMEOUT_MILLIS = 5_000L
    const val NO_HARNESS_TITLE = "No chat harness installed"
    const val OPEN_SPACE_SETTINGS = "Open Space Settings"
    const val STOP_TITLE = "Stop Scratch to open its Settings?"
    const val STOP_BODY = "Running kernels and terminals in this Space will end."
    const val STOP_CONFIRM = "Stop and open Settings"
    const val CANCEL = "Cancel"
    val scratch = SpaceConfig(id = SCRATCH_ID, name = SCRATCH_NAME, created = Instant.EPOCH)
  }
}
