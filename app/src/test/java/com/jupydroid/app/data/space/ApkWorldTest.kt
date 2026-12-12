package com.jupydroid.app.data.space

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * `etc/apk/world` is apk's own list of constraints (apk-world(5)), and a restore needs only its
 * package names: a pin the new image's repositories no longer carry is not re-added (ADR-0231).
 */
class ApkWorldTest {
  @Test
  fun parse_readsTheNameOfAPinnedConstraint() {
    assertEquals(setOf("busybox"), ApkWorld.parse("busybox=1.37.0-r31\n").names)
  }

  @Test
  fun parse_readsTheNameOfARepositoryTaggedConstraint() {
    assertEquals(setOf("tree"), ApkWorld.parse("tree@edge\n").names)
  }

  @Test
  fun parse_readsTheNameOfAVersionRangedConstraint() {
    assertEquals(setOf("libssl3"), ApkWorld.parse("libssl3>~3.5.10-r0\n").names)
  }

  /** `!name` is a conflict: it names no package to install, so a restore must not add it. */
  @Test
  fun parse_ignoresAConflict() {
    assertEquals(emptySet<String>(), ApkWorld.parse("!unwanted\n").names)
  }

  @Test
  fun parse_ignoresCommentsAndBlankLines() {
    assertEquals(setOf("git"), ApkWorld.parse("# the image's own\n\ngit\n").names)
  }

  /** The same package at two pins is the same name: a bump must not re-add the image's own packages. */
  @Test
  fun minus_comparesNamesNotTheirPins() {
    val installed = ApkWorld.parse("busybox=1.37.0-r31\n")
    val image = ApkWorld.parse("busybox=1.36.0-r0\n")

    assertEquals(emptySet<String>(), (installed - image).names)
  }

  @Test
  fun minus_keepsWhatOnlyTheLeftWorldCarries() {
    val installed = ApkWorld.parse("git\ntree\n")
    val image = ApkWorld.parse("git\n")

    assertEquals(setOf("tree"), (installed - image).names)
  }

  /** A record is a set on disk; the order a restore adds them in is this one, not a hash's. */
  @Test
  fun sortedNames_areInTheOrderARestoreAddsThem() {
    assertEquals(listOf("git", "tree", "wget"), ApkWorld.parse("wget\ntree\ngit\n").sortedNames())
  }
}
