package com.jupydroid.app.data.space

/**
 * The packages an apk world file names, parsed once at the boundary.
 *
 * A line is `[!]name{@tag}{[<>~=]version}` (apk-world(5); the shipped image's `etc/apk/world`
 * carries both plain names and `=version` pins). A restore re-adds names alone, because a pin the
 * new image's repositories no longer carry leaves no file to lie beside a newer one (ADR-0231). A
 * `!name` conflict names no package to install, and a token outside apk's own alphabet is
 * ignored, so a hand-edited world cannot reach the shell script a restore builds.
 */
internal data class ApkWorld(val names: Set<String>) {
  /** What this world names that [other] does not; two pins of one package are the same package. */
  operator fun minus(other: ApkWorld): ApkWorld = ApkWorld(names - other.names)

  /** The names in the order a restore adds them, so two starts ask apk for the same list. */
  fun sortedNames(): List<String> = names.sorted()

  companion object {
    /** The names [text] records, without pins, tags, conflicts, comments or blank lines. */
    fun parse(text: String): ApkWorld {
      val lines = text.lineSequence()
      val names = lines.mapNotNull(::nameIn)
      return ApkWorld(names.toSet())
    }
  }
}

/** `[!]name{@tag}{[<>~=]version}` up to its first constraint character (apk-world(5)). */
private val PACKAGE_NAME = Regex("^([a-z0-9][a-z0-9+._-]*)")

/**
 * The package [line] names, or null for a comment, a blank line or a conflict.
 *
 * apk stores what a person typed, so the constraint after the name is theirs to change; the name
 * is the part a restore can ask for again.
 */
private fun nameIn(line: String): String? {
  val trimmed = line.trim()
  val match = PACKAGE_NAME.find(trimmed) ?: return null
  val groups = match.groupValues
  return groups[1]
}
