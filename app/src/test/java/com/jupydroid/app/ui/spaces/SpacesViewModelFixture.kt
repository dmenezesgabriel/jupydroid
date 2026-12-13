@file:OptIn(ExperimentalCoroutinesApi::class)

package com.jupydroid.app.ui.spaces

import com.jupydroid.app.MainDispatcherRule
import com.jupydroid.app.data.fake.FakeKernelSpecs
import com.jupydroid.app.data.fake.FakeLanguageServerPort
import com.jupydroid.app.data.fake.FakeSpaceEnvironments
import com.jupydroid.app.data.fake.FakeSpaceRepository
import com.jupydroid.app.data.fake.FakeSpaceServers
import com.jupydroid.app.data.fake.FakeSpaceSizes
import com.jupydroid.app.domain.model.BASE_SPACE
import com.jupydroid.app.domain.model.KernelSpec
import com.jupydroid.app.domain.model.PythonEnvironment
import com.jupydroid.app.domain.model.Space
import com.jupydroid.app.domain.model.SpaceConfig
import com.jupydroid.app.domain.port.KernelSpecModels
import com.jupydroid.app.domain.port.KernelSpecs
import com.jupydroid.app.domain.port.SpaceEnvironments
import com.jupydroid.app.domain.port.SpaceRepository
import com.jupydroid.app.domain.port.SpaceServers
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import org.junit.Rule

/**
 * What the three Spaces-panel suites share: the five fakes a [SpacesViewModel] is built over, the
 * ids a listing reads back, and the doubles that gate, refuse or witness an act.
 *
 * A base class rather than copied fakes because what is shared is one disk and one server set: a
 * test's `configure`, `delete` or language-server stop is read off the same objects the row was
 * listed from.
 */
open class SpacesViewModelFixture {
  @get:Rule val mainDispatcherRule = MainDispatcherRule()

  internal val repository = FakeSpaceRepository()
  internal val servers = FakeSpaceServers()
  internal val environments = FakeSpaceEnvironments(mapOf(BASE_SPACE.id to listOf(STATS)))

  /** Weighs base and the ids a create from it mints, so no row here reads as a refused Space. */
  internal val sizes = FakeSpaceSizes(mapOf(BASE_SPACE.id to 0L, "space-1" to 0L, "space-2" to 0L))
  internal val kernelSpecs = ReadCountingKernelSpecs(
    FakeKernelSpecs(KernelSpecModels(default = "python3", specs = listOf(PYTHON3_SPEC, STATS_SPEC))),
  )

  internal fun ids(model: SpacesViewModel) = model.uiState.value.spaces.map { it.id }
}

/** Answers its first listing at once, and every later one only once [release] completes. */
internal class RereadGatedSpaceEnvironments(private val fake: SpaceEnvironments) : SpaceEnvironments by fake {
  val release = CompletableDeferred<Unit>()
  private var listings = 0

  override suspend fun environments(spaceId: String): List<PythonEnvironment> {
    if (listings++ > 0) release.await()
    return fake.environments(spaceId)
  }
}

/** Answers as [fake] does, counting how often the catalogue was read. */
internal class ReadCountingKernelSpecs(private val fake: KernelSpecs) : KernelSpecs {
  var reads = 0

  override suspend fun specs(space: Space): KernelSpecModels = fake.specs(space).also { reads++ }
}

/** Holds every `create` until [release] completes, so a test can look at the panel mid-act. */
internal class GatedSpaceRepository(private val fake: SpaceRepository) : SpaceRepository by fake {
  val release = CompletableDeferred<Unit>()

  override suspend fun create(name: String, onProgress: suspend (Float) -> Unit): SpaceConfig {
    release.await()
    return fake.create(name, onProgress)
  }
}

/** Reports one mid-copy fraction, then holds until [release] - a create caught mid-copy. */
internal class ReportingSpaceRepository(private val fake: SpaceRepository) : SpaceRepository by fake {
  val release = CompletableDeferred<Unit>()

  override suspend fun create(name: String, onProgress: suspend (Float) -> Unit): SpaceConfig {
    onProgress(0.5f)
    release.await()
    return fake.create(name, onProgress)
  }
}

/** A disk that stops answering `spaces()` once [refusingList] is set. */
internal class RefusingSpaceRepository(private val fake: SpaceRepository) : SpaceRepository by fake {
  var refusingList = false

  override suspend fun spaces(): List<SpaceConfig> {
    check(!refusingList) { REFUSAL }
    return fake.spaces()
  }

  companion object {
    const val REFUSAL = "could not list 'files/spaces'"
  }
}

/** Records which Spaces were running, and which language servers stopped, when `delete` reached the disk. */
internal class DeleteWitnessSpaceRepository(
  private val fake: SpaceRepository,
  private val servers: SpaceServers,
  private val languageServer: FakeLanguageServerPort? = null,
) : SpaceRepository by fake {
  var runningAtDelete: Set<String>? = null
  var languageServerStoppedAtDelete: List<String>? = null

  override suspend fun delete(id: String) {
    runningAtDelete = servers.running.value
    languageServerStoppedAtDelete = languageServer?.stoppedSpaces
    fake.delete(id)
  }
}

/** A server that outlives its `stop`, as `JupyterServerLauncher` keeps one past its wait. */
internal class OutlivingSpaceServers(private val fake: SpaceServers) : SpaceServers by fake {
  override suspend fun stop(spaceId: String) = Unit
}

/**
 * The environment base lists, and the two kernelspecs every suite's disk offers. Top-level because a
 * fixture property named `STATS` is what `VariableNaming` refuses, and these are values, not state.
 */
internal val STATS = PythonEnvironment("envs/stats", hasIpykernel = true)
internal val PYTHON3_SPEC = KernelSpec("python3", "Python 3", "python")
internal val STATS_SPEC = KernelSpec("stats", "Python (stats)", "python")
