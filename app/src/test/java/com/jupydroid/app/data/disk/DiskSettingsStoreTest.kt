package com.jupydroid.app.data.disk

import com.jupydroid.app.domain.model.ThemeOverride
import com.jupydroid.app.domain.model.ThemeSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

/**
 * The one JSON file store behind the five settings ports: when it reads, that it reads once, and
 * what it does when the filesystem refuses.
 */
class DiskSettingsStoreTest {
  @get:Rule val temp = TemporaryFolder()

  private val stateDir: File get() = File(temp.root, "state")

  private val storeFile: File get() = File(stateDir, FILE_NAME)

  private fun openStore(): DiskSettingsStore<ThemeSettings> = DiskSettingsStore(
    stateDir = stateDir,
    fileName = FILE_NAME,
    serializer = ThemeSettings.serializer(),
    fallback = ThemeSettings(),
  )

  /**
   * A store is built on the thread that draws a launch's first frame, so its construction reads
   * nothing: the value is the file's at the moment something asks, not at the moment it is built.
   */
  @Test
  fun theFileIsReadOnFirstCollectionAndNotAtConstruction() = runTest {
    stateDir.mkdirs()
    storeFile.writeText(stored(ThemeOverride.DARK))
    val values = openStore().values()
    storeFile.writeText(stored(ThemeOverride.LIGHT))

    assertEquals(ThemeOverride.LIGHT, readOne(values).override)
  }

  /** The file is the record, read once: the flow repeats what was read until a write replaces it. */
  @Test
  fun theFileIsReadOnce() = runTest {
    stateDir.mkdirs()
    storeFile.writeText(stored(ThemeOverride.DARK))
    val values = openStore().values()

    readOne(values)
    storeFile.writeText(stored(ThemeOverride.LIGHT))

    assertEquals(ThemeOverride.DARK, readOne(values).override)
  }

  /**
   * A write issued before anything has collected still lands, and lands whole: the store reads what
   * the file holds first, replaces it, and publishes only after the filesystem kept the replacement.
   */
  @Test
  fun aWriteBeforeAnyCollectionLands() = runTest {
    stateDir.mkdirs()
    storeFile.writeText(stored(ThemeOverride.DARK))
    val store = openStore()

    store.update(ThemeSettings(override = ThemeOverride.LIGHT))

    assertEquals(ThemeOverride.LIGHT, readOne(store.values()).override)
    assertEquals(stored(ThemeOverride.LIGHT), storeFile.readText())
  }

  /** A store written by something else must not take the app down: the default is the answer. */
  @Test
  fun anUnreadableFileReadsAsTheDefault() = runTest {
    stateDir.mkdirs()
    storeFile.writeText("{ not json")
    val values = openStore().values()

    assertEquals(ThemeSettings(), readOne(values))
  }

  /** A write the filesystem refuses is thrown, and the flow keeps the value it last read. */
  @Test
  fun aRefusedWritePublishesNothing() = runTest {
    stateDir.mkdirs()
    storeFile.mkdirs()
    val store = openStore()

    val refused = runCatching { store.update(ThemeSettings(override = ThemeOverride.LIGHT)) }

    assertTrue("expected an IOException, got ${refused.exceptionOrNull()}", refused.exceptionOrNull() is IOException)
    assertEquals(ThemeSettings(), readOne(store.values()))
  }

  private suspend fun readOne(values: Flow<ThemeSettings>): ThemeSettings = values.first()

  private fun stored(override: ThemeOverride): String =
    Json.encodeToString(ThemeSettings.serializer(), ThemeSettings(override))

  private companion object {
    const val FILE_NAME = "theme-settings.json"
  }
}
