package com.jupydroid.app.data.space

import com.jupydroid.app.property.PropertyRuns
import org.jetbrains.jetCheck.Generator
import org.jetbrains.jetCheck.IntDistribution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

/**
 * What a start's clear leaves behind, over the class of trees a killed run can leave rather than the
 * one a report carried (ADR-0211, ADR-0213).
 *
 * A start empties `run/` and `tmp/` so only its own files sit beside it (ADR-0128, ADR-0203). The
 * class is every shape a directory tree takes - nested names, names with spaces, links that stay
 * inside, links that point out, dangling links, a link to a directory outside - because the failure
 * this exists for is a clear that **follows** a link instead of unlinking it: what the link points at
 * disappears, silently.
 *
 * The oracle is the platform's own reading of the tree before and after (`Files.walk` without
 * following links), never the class's private helper, and the claim is exactly what a caller can
 * observe: the cleared directory exists and holds nothing, and no path beside it changed in any way -
 * not its name, not its kind, not its bytes.
 */
class SpaceDirsPropertyTest {
  @get:Rule val temp = TemporaryFolder()

  /** Each run builds its Space in a folder of its own, so one iteration's tree cannot colour another. */
  private var realms = 0

  @Test
  fun clearingTheRuntimeEmptiesItAndTouchesNothingOutside() {
    PropertyRuns.forAll(treesInsideTheRuntime()) { entries ->
      assertTheOnlyThingClearedIs("run", entries) { dirs -> dirs.clearRuntime() }
    }
  }

  @Test
  fun clearingTheScratchEmptiesItAndTouchesNothingOutside() {
    PropertyRuns.forAll(treesInsideTheRuntime()) { entries ->
      assertTheOnlyThingClearedIs("tmp", entries) { dirs -> dirs.clearScratch() }
    }
  }

  private fun assertTheOnlyThingClearedIs(directory: String, entries: List<RunEntry>, clear: (SpaceDirs) -> Unit) {
    val realm = temp.newFolder("realm-${realms++}")
    val dirs = aSpaceIn(realm, entries, directory)
    val cleared = File(dirs.spaceDir, directory)
    val before = snapshotOfRealmBeside(realm, cleared)

    clear(dirs)

    assertTrue("'$cleared' should still be a directory", cleared.isDirectory)
    val inside = Files.list(cleared.toPath()).use { paths -> paths.toList() }
    assertTrue("'$cleared' still holds $inside", inside.isEmpty())
    assertEquals("nothing beside '$cleared' may change", before, snapshotOfRealmBeside(realm, cleared))
  }

  /** A provisioned Space holding [entries] inside [directory], with the rest of the realm filled in. */
  private fun aSpaceIn(realm: File, entries: List<RunEntry>, directory: String): SpaceDirs {
    val dirs = SpaceDirs(File(realm, "space").apply { mkdirs() })
    dirs.ensure()
    File(dirs.workspace, "notes.txt").writeText("the workspace keeps this")
    File(dirs.tmp, "scratch.txt").writeText("the scratch keeps this")
    File(realm, "outside").mkdirs()
    File(realm, "outside/keep.txt").writeText("outside keeps this")
    File(realm, "outside/tree").mkdirs()
    File(realm, "outside/tree/inner.txt").writeText("and this")
    File(dirs.runtime, "inside.txt").writeText("a sibling the links below point at")
    val cleared = File(dirs.spaceDir, directory)
    entries.forEach { entry -> materialize(cleared, entry, File(realm, "outside")) }
    return dirs
  }

  private fun materialize(cleared: File, entry: RunEntry, outside: File) {
    val target = File(cleared, entry.path)
    val parent = target.parentFile
    parent?.mkdirs()
    when (entry.shape) {
      RunShape.FILE -> target.writeText(entry.path)
      RunShape.DIRECTORY -> target.mkdirs()
      RunShape.LINK_INSIDE -> Files.createSymbolicLink(target.toPath(), File(cleared, "inside.txt").toPath())
      RunShape.LINK_OUT -> Files.createSymbolicLink(target.toPath(), File(outside, "keep.txt").toPath())
      RunShape.LINK_TO_A_DIRECTORY_OUT -> Files.createSymbolicLink(target.toPath(), File(outside, "tree").toPath())
      RunShape.LINK_DANGLING -> Files.createSymbolicLink(target.toPath(), File(outside, "nowhere").toPath())
    }
  }

  /**
   * Every path in [realm] except what is inside [cleared], by name, kind and bytes.
   *
   * `Files.walk` does not follow links unless asked, so a link describes itself rather than what it
   * points at - which is what makes a followed link visible as a change here.
   */
  private fun snapshotOfRealmBeside(realm: File, cleared: File): Map<String, String> {
    val realmPath = realm.toPath()
    val clearedPath = cleared.toPath()
    val paths = Files.walk(realmPath).use { stream -> stream.toList() }
    val beside = paths.filter { path -> path != realmPath && !path.startsWith(clearedPath) }
    return beside.associate { path ->
      val relative = realmPath.relativize(path)
      relative.toString() to describe(path)
    }
  }

  private fun describe(path: Path): String {
    if (Files.isSymbolicLink(path)) return "link -> ${Files.readSymbolicLink(path)}"
    return contentsOrKindOf(path)
  }

  private fun contentsOrKindOf(path: Path): String {
    if (Files.isDirectory(path)) return "directory"
    return Files.readString(path)
  }

  /** Trees the runtime or the scratch can hold, each entry under a root of its own so none collide. */
  private fun treesInsideTheRuntime(): Generator<List<RunEntry>> =
    Generator.listsOf(IntDistribution.uniform(0, 5), entry()).map { entries ->
      entries.mapIndexed { index, entry -> entry.copy(path = "$index-${entry.path}") }
    }

  private fun entry(): Generator<RunEntry> =
    Generator.zipWith(pathInsideTheRuntime(), Generator.sampledFrom(RunShape.entries)) { path, shape ->
      RunEntry(path, shape)
    }

  private fun pathInsideTheRuntime(): Generator<String> {
    val segments = Generator.listsOf(IntDistribution.uniform(1, 3), segments())
    return segments.map { parts -> parts.joinToString("/") }
  }

  private fun segments(): Generator<String> = Generator.sampledFrom("a", "b", "sub", "x y", "ü", ".hidden", "a.b")
}

/** One entry of a cleared directory: the name it carries and the shape it takes there. */
private data class RunEntry(val path: String, val shape: RunShape)

/** The shapes a clear has to handle without following anything. */
private enum class RunShape {
  FILE,
  DIRECTORY,
  LINK_INSIDE,
  LINK_OUT,
  LINK_TO_A_DIRECTORY_OUT,
  LINK_DANGLING,
}
