package com.jupydroid.app.domain.model

import com.jupydroid.app.property.PropertyRuns
import org.jetbrains.jetCheck.Generator
import org.jetbrains.jetCheck.IntDistribution
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Where a rename puts a path, over the class of names, rather than the two examples a report
 * carried (ADR-0211).
 *
 * [pathAfterRename] is what every open document follows a move by
 * (`Context._onFileChanged`'s prefix match, corrected to whole segments), so the promise has two
 * halves: **every** path under the renamed folder moves, and **no other** path moves - the
 * reference's `indexOf(oldPath) === 0` retargets `foobar/x` when `foo` moved, which is the defect
 * this class generated the collision for (`a` against `ab`).
 *
 * The oracle is written here as segment lists, never as the string prefix the implementation
 * tests - the value property's expected answer comes from the rule, not from the code.
 */
class NotebookFileNamePropertyTest {
  @Test
  fun aRenameMovesEveryPathUnderTheOldNameAndNoOther() {
    PropertyRuns.forAll(renameCases()) { case ->
      assertEquals("pathAfterRename(${case.describe()})", case.expected, pathAfterRename(case.path, case.from, case.to))
    }
  }

  @Test
  fun renamingANotebookKeepsTheFolderItLivesIn() {
    PropertyRuns.forAll(idsAndNames()) { (id, name) ->
      val renamed = idBeside(id, name)
      assertEquals("idBeside('$id', '$name') changed the folder", folderOf(id), folderOf(renamed))
      assertEquals("idBeside('$id', '$name') changed the leaf", name, renamed.substringAfterLast('/'))
    }
  }
}

/** One rename and one path it may or may not move, with the answer the rule gives it. */
private class RenameCase(val path: String, val from: String, val to: String) {
  /** The move, by whole segments: `path == from`, or `path` under `from` and then under `to`. */
  val expected: String? = segmentsOf(path).let { target ->
    val source = segmentsOf(from)
    if (target.size < source.size || target.subList(0, source.size) != source) return@let null
    (segmentsOf(to) + target.drop(source.size)).joinToString("/")
  }

  fun describe(): String = "\"$path\", from = \"$from\", to = \"$to\""
}

private fun segmentsOf(path: String): List<String> = path.split('/')

/** The folder a path sits in, or "" at the root - the part a rename never changes. */
private fun folderOf(path: String): String = path.substringBeforeLast('/', missingDelimiterValue = "")

private fun renameCases(): Generator<RenameCase> {
  val ends = Generator.zipWith(segments(1, 3), segments(1, 3)) { from, to -> from to to }
  return Generator.zipWith(segments(1, 4), ends) { path, (from, to) ->
    RenameCase(path.joinToString("/"), from.joinToString("/"), to.joinToString("/"))
  }
}

private fun idsAndNames(): Generator<Pair<String, String>> =
  Generator.zipWith(segments(1, 3), Generator.sampledFrom(NAMES)) { id, name ->
    id.joinToString("/") to name
  }

private fun segments(from: Int, to: Int): Generator<List<String>> =
  Generator.listsOf(IntDistribution.uniform(from, to), Generator.sampledFrom(SEGMENTS))

/**
 * Names built to collide by text and not by segment - `a` with `ab`, `reports` with `reports2` -
 * beside the shapes a workspace really holds.
 */
private val SEGMENTS = listOf("a", "ab", "a.ipynb", "reports", "reports2", "notes.txt", "x")

private val NAMES = listOf("b.ipynb", "final.ipynb", "notes 2.txt", "a")
