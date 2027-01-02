package com.jupydroid.app

import androidx.compose.material3.SnackbarHostState
import com.jupydroid.app.import.SharedNotebook
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * A VIEW intent, its settle act and its refusal snackbar, as one value. The landing is built from it
 * once per recomposition, so two requests over the same notebook and the same reports are one request.
 */
class ImportRequestTest {
  private val onConsumed: () -> Unit = {}
  private val reports = SnackbarHostState()

  @Test
  fun theSameRequestTwiceIsOneValue() {
    val first = request()
    val second = request()

    assertEquals(first, second)
    assertEquals(first.hashCode(), second.hashCode())
  }

  @Test
  fun anotherSharedNotebookIsAnotherRequest() {
    assertNotEquals(request(), request(shared = null))
  }

  /** The shell's default: nothing was shared, so the effect has nothing to land. */
  @Test
  fun theDefaultRequestSharesNothing() {
    assertNull(ImportRequest.nothingShared().shared)
  }

  private fun request(shared: SharedNotebook? = SHARED) = ImportRequest(
    shared = shared,
    onConsumed = onConsumed,
    reports = reports,
  )
}

private val SHARED = SharedNotebook("content://media/external/file/7", "Shared analysis.ipynb")
