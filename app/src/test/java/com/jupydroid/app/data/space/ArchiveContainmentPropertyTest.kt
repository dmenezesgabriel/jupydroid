package com.jupydroid.app.data.space

import com.jupydroid.app.property.PropertyRuns
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.jetbrains.jetCheck.Generator
import org.jetbrains.jetCheck.IntDistribution
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files
import java.nio.file.Path

/**
 * What an archive may write where, over the class of names and link targets rather than the one an
 * advisory carried (ADR-0211).
 *
 * The invariants are the two ADR-0207 states: an entry **lands** where its name says and only
 * inside the root - through a link the archive itself created, or through `..` - and a relative
 * link target is refused when it climbs out, while an absolute one is guest-rooted and taken as
 * stated. The oracle is `java.io.File.canonicalFile` and `java.nio.file.Path`, never the class's
 * own private `isInside`, so a change to the implementation cannot move the test with it.
 *
 * The tree carries the two shapes that make the rules differ: `escape` is a link out of the root, so
 * an entry *through* it is refused, and `inside` is a link within it, so an entry through that one
 * is not. The model is fed the name the **entry** carries, because a tar name is sanitised on the
 * way in and the class is handed that.
 */
class ArchiveContainmentPropertyTest {
  @get:Rule val temp = TemporaryFolder()

  private lateinit var root: File
  private lateinit var containment: ArchiveContainment

  @Before
  fun setUp() {
    root = File(temp.root, "root").apply { mkdirs() }
    File(root, "sub").mkdirs()
    File(temp.root, "outside").mkdirs()
    Files.createSymbolicLink(File(root, "escape").toPath(), File("../outside").toPath())
    Files.createSymbolicLink(File(root, "inside").toPath(), File("sub").toPath())
    containment = ArchiveContainment(root)
  }

  /** Whatever an entry is accepted at, it is a place inside the root by the platform's own reading. */
  @Test
  fun anAcceptedEntryLandsInsideTheRoot() {
    PropertyRuns.forAll(names()) { name ->
      val archiveEntry = entry(name)
      val destination = accepted { containment.destinationFor(archiveEntry) }
      if (destination != null) assertInsideTheRoot(destination, "entry '${archiveEntry.name}'")
    }
  }

  /** The refusal is exactly the two rules: the name normalises inside, and its directory resolves inside. */
  @Test
  fun anEntryIsRefusedExactlyWhenItNormalisesOutside() {
    PropertyRuns.forAll(names()) { name ->
      val archiveEntry = entry(name)
      val refused = refused { containment.destinationFor(archiveEntry) }
      assertEquals("entry '${archiveEntry.name}'", !normalisesInside(archiveEntry.name), refused)
    }
  }

  /** A hard link is copied *from* a name, and that name is addressed by the same rule. */
  @Test
  fun anAcceptedHardlinkSourceIsInsideTheRoot() {
    PropertyRuns.forAll(names()) { linkName ->
      val archiveEntry = entry("a", linkName)
      val source = accepted { containment.sourceFor(archiveEntry) }
      if (source != null) assertInsideTheRoot(source, "hardlink '${archiveEntry.linkName}'")
    }
  }

  /** An absolute target is guest-rooted - proot resolves it inside the Space - so it is kept as stated. */
  @Test
  fun anAbsoluteLinkTargetIsTakenAsStated() {
    PropertyRuns.forAll(absoluteTargets()) { target ->
      val archiveEntry = entry("a/b", target)
      assertEquals(archiveEntry.linkName, containment.targetFor(archiveEntry))
    }
  }

  /** A relative target resolves against the entry's own directory, and climbs out only when it is refused. */
  @Test
  fun aRelativeLinkTargetIsRefusedExactlyWhenItClimbsOut() {
    PropertyRuns.forAll(Generator.zipWith(names(), relativeTargets()) { name, target -> name to target }) { pair ->
      val (name, target) = pair
      val archiveEntry = entry(name, target)
      val refused = refused { containment.targetFor(archiveEntry) }
      val expected = !relativeTargetStaysInside(archiveEntry.name, archiveEntry.linkName)
      assertEquals("entry '${archiveEntry.name}' -> '${archiveEntry.linkName}'", expected, refused)
    }
  }

  /** The refusal names the entry and the root, which is what a person reads in the log. */
  @Test
  fun aRefusalNamesTheEntryAndTheRoot() {
    PropertyRuns.forAll(names()) { name ->
      val archiveEntry = entry(name)
      val message = messageOf { containment.destinationFor(archiveEntry) } ?: return@forAll
      assertTrue("'${archiveEntry.name}' refusal was '$message'", message.contains("'${archiveEntry.name}'"))
      assertTrue("'${archiveEntry.name}' refusal was '$message'", message.contains(root.path))
    }
  }

  /**
   * A name is accepted exactly while the platform reads it as inside the root.
   *
   * The first rule is lexical - the final component is kept as named, because on a re-extract it is
   * the loader link this entry replaces - and the second is the directory it passes through, which
   * `canonicalFile` follows.
   */
  private fun normalisesInside(name: String): Boolean {
    val rootPath = rootPath()
    val candidate = rootPath.resolve(name)
    val named = candidate.normalize()
    if (!named.startsWith(rootPath)) return false
    return named == rootPath || parentResolvesInside(named, name, rootPath)
  }

  /** The directory [named] sits in, resolved: the second of the two rules an accepted name satisfies. */
  private fun parentResolvesInside(named: Path, name: String, rootPath: Path): Boolean {
    val parent = requireNotNull(named.parent) { "entry '$name' normalises to '$named', which has no directory" }
    val parentFile = parent.toFile()
    val canonicalParent = parentFile.canonicalFile
    val canonicalPath = canonicalParent.toPath()
    return canonicalPath.startsWith(rootPath)
  }

  /** A relative target resolves against the entry's directory, as a plain path, and must stay inside. */
  private fun relativeTargetStaysInside(name: String, target: String): Boolean {
    if (File(target).isAbsolute) return true
    return normalisesInside(name) && targetResolvesInside(name, target)
  }

  private fun targetResolvesInside(name: String, target: String): Boolean {
    val rootPath = rootPath()
    val candidate = rootPath.resolve(name)
    val named = candidate.normalize()
    val parent = requireNotNull(named.parent) { "entry '$name' normalises to '$named', which has no directory" }
    val unresolved = parent.resolve(target)
    val resolved = unresolved.normalize()
    return resolved.startsWith(rootPath)
  }

  private fun rootPath(): Path {
    val rootFile = root.canonicalFile
    return rootFile.toPath()
  }

  private fun assertInsideTheRoot(candidate: File, what: String) {
    val candidateRootPath = rootPath()
    val candidatePath = candidate.toPath()
    val lexical = candidatePath.normalize()
    assertTrue("$what is '$lexical', outside '$candidateRootPath'", lexical.startsWith(candidateRootPath))
    if (lexical == candidateRootPath) return
    val parent = requireNotNull(candidate.parentFile) { "$what is '$candidate', which has no directory" }
    val canonicalParentFile = parent.canonicalFile
    val canonicalParent = canonicalParentFile.toPath()
    val message = "$what passes through '$canonicalParent', outside '$candidateRootPath'"
    assertTrue(message, canonicalParent.startsWith(candidateRootPath))
  }

  private fun entry(name: String, target: String = ""): TarArchiveEntry =
    TarArchiveEntry(name).apply { linkName = target }

  @Suppress("SwallowedException") // A refusal is the answer the property is asking for, not a failure.
  private fun <A> accepted(address: () -> A): A? = try {
    address()
  } catch (refusal: IllegalArgumentException) {
    null
  }

  private fun refused(address: () -> Unit): Boolean = accepted(address) == null

  private fun <A> messageOf(address: () -> A): String? = try {
    address()
    null
  } catch (refusal: IllegalArgumentException) {
    refusal.message
  }

  private fun names(): Generator<String> {
    val joined = Generator.listsOf(IntDistribution.uniform(0, 4), segments())
    return joined.map { segmentsOfName -> segmentsOfName.joinToString("/") }
  }

  private fun segments(): Generator<String> =
    Generator.sampledFrom("a", "b", "sub", "inside", "escape", "..", ".", "", "a b", "ü", "x.tar.gz")

  private fun absoluteTargets(): Generator<String> {
    val names = Generator.stringsOf(Generator.asciiLowercaseChars())
    return names.map { name -> "/$name" }
  }

  private fun relativeTargets(): Generator<String> {
    val parts = Generator.listsOf(IntDistribution.uniform(0, 3), targetSegments())
    return parts.map { segmentsOfTarget -> segmentsOfTarget.joinToString("/") }
  }

  private fun targetSegments(): Generator<String> = Generator.sampledFrom("..", ".", "sub", "outside", "a", "b")
}
