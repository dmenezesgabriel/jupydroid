package com.jupydroid.app.data.space

import com.jupydroid.app.property.PropertyRuns
import kotlinx.coroutines.runBlocking
import org.jetbrains.jetCheck.Generator
import org.jetbrains.jetCheck.IntDistribution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Which spawn sockets are open, over the class of **running-set transitions** rather than the one
 * Stop→Run a report carried (ADR-0211, ADR-0213).
 *
 * A Space's spawn socket dies with it, so the registry owes two things to every sequence of starts
 * and stops: the sockets open are exactly the Spaces running, and a departure is closed **before**
 * any socket opens, so a name a Stop has just freed cannot be asked for while it is still held
 * (`GAP-233`). A socket that will not open or close is reported and the rest carry on - the
 * collector that drives this runs where a throw is the process.
 *
 * The oracle is the opener's own record of what it was asked for and the log of what was reported;
 * the class's private map is never read.
 */
class SpaceSpawnSocketsPropertyTest {
  @Test
  fun theSocketsOpenAreTheSpacesRunningAndEveryCloseComesBeforeAnyOpen() {
    PropertyRuns.forAll(scenarios()) { scenario ->
      val world = SpawnWorld(scenario)
      world.runAll(scenario.steps)
    }
  }
}

/** How a Space's socket behaves on the platform: it opens, the name is refused, or the bind throws. */
private enum class SpawnFate { OPENS, REFUSED, EXPLODES }

/** One scenario: what each Space's socket does, which closes fail, and the running sets in order. */
private data class SpawnScenario(
  val fates: Map<String, SpawnFate>,
  val stuck: Set<String>,
  val steps: List<Set<String>>,
)

private val SPACES = listOf("base", "thesis", "lab")

/**
 * The registry driven by an opener that answers as the platform can, beside what that answer owes.
 *
 * A socket whose close fails is still removed by the registry before the close is attempted, so it
 * never comes back as "still running": the world keeps the opener's record, not the class's map.
 */
private class SpawnWorld(scenario: SpawnScenario) {
  private val fates = scenario.fates
  private val stuck = scenario.stuck
  private val events = mutableListOf<String>()
  private val open = mutableSetOf<String>()
  private val log = RecordingSpaceLifecycleLog()
  private val sockets = SpaceSpawnSockets(open = { id -> openFor(id) }, log = log)
  private var reported = 0

  /** The whole sequence, one running-set at a time, as a start or a stop reports it. */
  fun runAll(steps: List<Set<String>>) = runBlocking {
    steps.forEach { running -> sync(running) }
  }

  suspend fun sync(running: Set<String>) {
    val from = events.size
    sockets.sync(running)
    assertOrdered(events.drop(from))
    val expected = running.filter { id -> fates.getValue(id) == SpawnFate.OPENS }
    assertEquals("sockets open after $running", expected.toSet(), open)
    val failures = log.failures
    assertEquals("failures reported after $running", reported, failures.size)
  }

  private fun openFor(id: String): SpawnSocket? = when (fates.getValue(id)) {
    SpawnFate.OPENS -> {
      events += "open:$id"
      open += id
      SpawnSocketOf(id)
    }
    SpawnFate.REFUSED -> {
      events += "refused:$id"
      null
    }
    SpawnFate.EXPLODES -> {
      events += "exploded:$id"
      reported += 1
      error("the bind for '$id' exploded; expected a listening socket")
    }
  }

  /** A close that fails still reports itself, and the name it could not free is the platform's. */
  private fun assertOrdered(call: List<String>) {
    val firstOpen = call.indexOfFirst { event -> event.startsWith("open:") }
    if (firstOpen == -1) return
    val indexed = call.withIndex()
    val lateClose = indexed.any { (index, event) -> event.startsWith("close:") && index > firstOpen }
    assertTrue("a close must precede every open, got $call", !lateClose)
  }

  private inner class SpawnSocketOf(private val id: String) : SpawnSocket {
    override suspend fun close() {
      events += "close:$id"
      open -= id
      if (id !in stuck) return
      reported += 1
      error("the close for '$id' failed; expected the name to be freed")
    }
  }
}

private fun scenarios(): Generator<SpawnScenario> {
  val tail = Generator.zipWith(spacesSubset(), steps()) { stuck, runs -> stuck to runs }
  return Generator.zipWith(fates(), tail) { fates, rest -> SpawnScenario(fates, rest.first, rest.second) }
}

/** One fate per Space, drawn independently so a scenario mixes every answer the platform gives. */
private fun fates(): Generator<Map<String, SpawnFate>> {
  val tail = Generator.zipWith(fate(), fate()) { second, third -> second to third }
  return Generator.zipWith(fate(), tail) { first, rest ->
    mapOf(SPACES[0] to first, SPACES[1] to rest.first, SPACES[2] to rest.second)
  }
}

private fun fate(): Generator<SpawnFate> = Generator.sampledFrom(SpawnFate.entries)

/** The running sets a sequence of starts and stops can ask the registry for. */
private fun steps(): Generator<List<Set<String>>> = Generator.listsOf(IntDistribution.uniform(0, 8), spacesSubset())

private fun spacesSubset(): Generator<Set<String>> =
  Generator.listsOf(IntDistribution.uniform(0, SPACES.size), Generator.sampledFrom(SPACES)).map { ids -> ids.toSet() }
