package com.jupydroid.callgraph

import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.file.Path

// The four families' written-down predicates: what each counts, and what it leaves alone. The
// fixture is the red proof — every assertion here names a line of `cases/EntryPoints.kt`.
class EntryPointCensusTest {
  private val fixtures =
    Path.of(
      requireNotNull(javaClass.getResource("/cases/EntryPoints.kt")) {
        "cases/EntryPoints.kt is not on the test classpath"
      }.toURI(),
    ).parent

  private val census = EntryPointCensus(CallGraphSession.over(listOf(fixtures)))

  private val entries: List<EntryPoint> = census.entryPoints()

  private val fixturePath: String = firstPath()

  private fun firstPath(): String {
    val first = entries.first()
    return first.path
  }

  @Test
  fun eachFamilyFindsItsPositiveAndNothingElse() {
    assertEquals(
      listOf(
        EntryPoint(EntryPointFamily.PLATFORM_CALLBACK, "PlatformEntry.compareTo", fixturePath, 4),
        EntryPoint(EntryPointFamily.UI_EVENT, "ScreenModel.runIt", fixturePath, 18),
        EntryPoint(EntryPointFamily.UI_EVENT, "ScreenModel.runItByReference", fixturePath, 19),
        EntryPoint(EntryPointFamily.RECOMPOSITION, "Screen", fixturePath, 28),
        EntryPoint(EntryPointFamily.RUNTIME_BODY, "launch at Screen", fixturePath, 32),
      ),
      entries,
    )
  }

  @Test
  fun anOverrideOfALocalSupertypeIsNotAPlatformCallback() {
    val names = entries.map { it.name }

    assertEquals(false, names.contains("LocalOverride.onLocal"))
  }

  @Test
  fun aPrivateViewModelMethodIsNotAUIEvent() {
    val names = entries.map { it.name }

    assertEquals(false, names.contains("ScreenModel.hidden"))
    assertEquals(false, names.contains("ScreenModel.hiddenByReference"))
  }

  @Test
  fun aReferenceOutsideAComposableIsNotAUIEvent() {
    val names = entries.map { it.name }

    assertEquals(false, names.contains("ScreenModel.runAway"))
  }

  @Test
  fun aFunctionThatIsOnlyCalledIsNotAnEntryPoint() {
    val names = entries.map { it.name }

    assertEquals(false, names.contains("helper"))
    assertEquals(false, names.contains("launch"))
  }
}
