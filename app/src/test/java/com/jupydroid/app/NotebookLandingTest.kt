package com.jupydroid.app

import androidx.compose.material3.SnackbarHostState
import androidx.navigation3.runtime.NavKey
import com.jupydroid.app.data.fake.FakeSharedDocumentReader
import com.jupydroid.app.di.AppContainer
import com.jupydroid.app.di.AppPlatformPorts
import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.import.SharedNotebook
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

/**
 * One VIEW intent is one value, and landing it is that value's own act.
 *
 * [ImportedNotebookEffect] was told six things: what was shared, the container that lands it, the
 * stack it lands on, the two acts that finish it and the snackbar a refusal is reported through.
 * They travel as [NotebookLanding] - one holder of values **and** acts, which ADR-0245 refuses for
 * a composable Compose may skip and ADR-0246 allows where the builder already holds the acts: an
 * effect emits nothing and its only observable is the key of its `LaunchedEffect`, so a fresh value
 * per recomposition costs nothing (ADR-0241).
 *
 * ```
 * ImportedNotebookEffect(
 *   NotebookLanding(sharedNotebook, appContainer, backStack, openDocument, onImportConsumed, reports),
 * )
 * ```
 */
class NotebookLandingTest {
  @Test
  fun theSameLandingTwiceIsOneValue() {
    val first = landing()
    val second = landing()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  /**
   * The notebook to land is the key the effect launches on, so no request is another value - and a
   * request already settled is a third, which is what stops it landing twice.
   */
  @Test
  fun anotherRequestIsAnotherLanding() {
    assertNotEquals(landing(), landing(shared = null))
    assertNotEquals(landing(), landing(shared = SharedNotebook("content://media/external/file/8", "other.ipynb")))
  }

  /** A shared notebook lands first and is opened after, which is what "view, not merely list" means. */
  @Test
  fun aSharedNotebookIsOpenedAndItsRequestConsumed() = runTest {
    val backStack = mutableListOf<NavKey>(SpacesHome)
    val container = AppContainer(
      platform = AppPlatformPorts(
        sharedDocumentReader = FakeSharedDocumentReader(mapOf(SHARED.uri to BYTES)),
      ),
    )

    val ports = container.portsOf(BASE_SPACE.id)
    val workspace = ports.workspaceRepository

    landing(container = container, backStack = backStack).land(reportScope())

    assertEquals(listOf(SHARED.fileName), opened)
    assertEquals(listOf<NavKey>(SpacesHome, Explorer(BASE_SPACE.id)), backStack)
    val landed = opened.single()
    assertEquals(String(BYTES), workspace.readText(landed))
    assertEquals("the request is settled the moment it lands", 1, consumed)
  }

  /**
   * A file that cannot be read opens nothing and still consumes the request, so the intent is not
   * replayed on the next composition - and the refusal is the snackbar's, not the stack's.
   */
  @Test
  fun aRefusedImportOpensNothingAndIsStillConsumed() = runTest {
    val backStack = mutableListOf<NavKey>(SpacesHome)

    landing(backStack = backStack).land(reportScope())

    assertEquals(emptyList<String>(), opened)
    assertEquals(listOf<NavKey>(SpacesHome), backStack)
    assertEquals(1, consumed)
  }

  /**
   * The landing one recomposition of the shell builds: every field a reference the shell already
   * holds, which is the rule a holder that has to compare equal follows (ADR-0246).
   */
  private fun landing(
    shared: SharedNotebook? = SHARED,
    container: AppContainer = this.container,
    backStack: MutableList<NavKey> = stack,
  ) = NotebookLanding(
    request = ImportRequest(shared = shared, onConsumed = onConsumed, reports = reports),
    appContainer = container,
    backStack = backStack,
    openDocument = opened::add,
  )

  /**
   * A scope of its own, so the snackbar a refusal is reported through never has to be dismissed:
   * nothing here awaits it, which is the effect's own arrangement (`rememberCoroutineScope`).
   */
  private fun reportScope() = CoroutineScope(Job())

  private val container = AppContainer()
  private val reports = SnackbarHostState()
  private val stack = mutableListOf<NavKey>(SpacesHome)
  private val opened = mutableListOf<String>()
  private val onConsumed: () -> Unit = { consumed += 1 }
  private var consumed = 0
}

private val SHARED = SharedNotebook("content://media/external/file/7", "Shared analysis.ipynb")

private val BYTES = """{"cells": []}""".toByteArray()
