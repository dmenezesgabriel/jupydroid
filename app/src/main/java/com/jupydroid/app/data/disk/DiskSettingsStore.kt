@file:Suppress("SwallowedException")

package com.jupydroid.app.data.disk

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

/**
 * One settings file in [stateDir], typed by [serializer], behind a flow of its value.
 *
 * **Nothing is read until something asks.** The container builds all five settings stores while the
 * launch's first frame is being drawn, so a constructor that read its file put five synchronous
 * reads on that frame (`GAP-241`). [load] runs on [ioDispatcher], at most once per store, the first
 * time a collector asks for the value or an update needs to know it; [update] writes the file
 * atomically and publishes only after the filesystem kept it, as each store did before there was one.
 *
 * ```
 * val store = DiskSettingsStore(stateDir, "theme-settings.json", ThemeSettings.serializer(), ThemeSettings())
 * store.values.first()   // reads the file here, not when the store was built
 * ```
 */
internal class DiskSettingsStore<T>(
  private val stateDir: File,
  private val fileName: String,
  private val serializer: KSerializer<T>,
  private val fallback: T,
  private val json: Json = Json { ignoreUnknownKeys = true },
  private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
  private val settings = MutableStateFlow(fallback)

  /** One read for every collector, and a write that finds the read done: neither waits on the other's order. */
  private val loadMutex = Mutex()
  private val writeMutex = Mutex()
  private var loaded = false

  /** The value, read on the first collection - not when the store was built - and every write after. */
  fun values(): Flow<T> = settings.onStart { load() }

  /** Reads the file once, on [ioDispatcher]; every later call returns what that read published. */
  suspend fun load() {
    loadMutex.withLock {
      if (loaded) return
      val read = withContext(ioDispatcher) { readValidated() }
      settings.value = read
      loaded = true
    }
  }

  /** Replaces the file's contents, then publishes them; a refused write throws and publishes nothing. */
  suspend fun update(value: T) {
    load()
    withContext(ioDispatcher) {
      writeMutex.withLock {
        stateDir.mkdirs()
        storeFile().writeTextAtomically(json.encodeToString(serializer, value))
        settings.value = value
      }
    }
  }

  /** A file that cannot be parsed or read is the default, the guard every settings store carries. */
  private fun readValidated(): T = try {
    json.decodeFromString(serializer, storeFile().readText())
  } catch (failure: SerializationException) {
    fallback
  } catch (failure: IOException) {
    fallback
  }

  private fun storeFile() = File(stateDir, fileName)
}
