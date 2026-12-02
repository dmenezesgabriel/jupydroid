package com.jupydroid.app.glob

/**
 * One glob pattern, matched against a whole path.
 *
 * `parseRegExp` + `toRegExp` (`src/vs/base/common/glob.ts:108-256`, `:525-536`), which is the
 * language both of the reference's exclude settings are written in and the language its search
 * boxes accept.
 *
 * **Transcribed rather than handed to `java.nio`'s `"glob:"` `PathMatcher`, and a measurement is
 * why.** A leading globstar there requires a separator to be present: on this machine's JDK,
 * `getPathMatcher("glob:` globstar `/node_modules")` matches `a/node_modules` and does **not**
 * match `node_modules`. Every one of the reference's eight registered exclude defaults is written
 * that way, so the platform matcher would have quietly failed to exclude a top-level
 * `node_modules` while excluding a nested one - a search that misses files, or reports them, with
 * nothing to say it did.
 *
 * Compiled once, matched many - a workspace walk asks the same pattern of every path it reaches.
 *
 * ```
 * PathGlob(globstar + slash + starDotPy).matches("reports/deep/notes.py")   // true
 * ```
 *
 * The example is spelled rather than written: Kotlin nests block comments, so a literal glob
 * carrying a slash-star opens one inside this doc.
 *
 * @param pattern the glob, with `/` as its separator - paths here are workspace-relative and
 *   POSIX throughout, so the reference's `[/\\]` is narrowed to the one this app can produce.
 */
class PathGlob(private val pattern: String) {
  /**
   * `Regex.matches` **is** `toRegExp`'s `^…$` - it requires the whole input, and this regex has no
   * `MULTILINE`, so the two are the same assertion with one less thing to get wrong.
   */
  private val regex = Regex(globRegexOf(pattern))

  fun matches(path: String): Boolean = regex.matches(path)

  override fun toString(): String = pattern
}

/**
 * `parseRegExp` - the pattern as the regular expression source it denotes.
 *
 * Internal rather than private because [PathGlob] is not its only caller: a brace choice is itself
 * a pattern, and the reference recurses here for exactly that (`glob.ts:203`).
 */
internal fun globRegexOf(pattern: String): String {
  if (pattern.isEmpty()) return ""
  val segments = splitGlobAware(pattern, '/')
  // *"Special case where we only have globstars"* - the whole thing is `.*`.
  val allGlobstars = segments.all { segment -> segment == GLOBSTAR }
  return ".*".takeIf { allGlobstars } ?: segmentsRegex(segments)
}

/** The `/`-separated segments, joined - `parseRegExp`'s `forEach` over them (`glob.ts:126-247`). */
private fun segmentsRegex(segments: List<String>): String {
  val source = StringBuilder()
  segments.forEachIndexed { at, segment ->
    val afterAGlobstar = at > 0 && segments[at - 1] == GLOBSTAR
    val globstar = segment == GLOBSTAR
    if (globstar && afterAGlobstar) return@forEachIndexed
    if (globstar) {
      source.append(starsRegex(2, isLast = at == segments.lastIndex))
      return@forEachIndexed
    }
    source.append(segmentRegex(segment))
    source.append(tailSeparator(segments, at))
  }
  return source.toString()
}

/**
 * `starsToRegExp` (`glob.ts:51-64`).
 *
 * One star is *"any number of characters except path separator"*, non-greedy. Two are the
 * separator-crossing group, which gains a `/`-then-value alternative when nothing follows it -
 * that is what lets a trailing globstar match a file rather than only a directory.
 */
private fun starsRegex(stars: Int, isLast: Boolean): String {
  val single = "$NO_PATH*?"
  val lastAlternativeText = "|$PATH$NO_PATH+"
  val lastAlternative = lastAlternativeText.takeIf { isLast }
  val many = "(?:$PATH|$NO_PATH+$PATH${lastAlternative.orEmpty()})*?"
  val manyStars = many.takeIf { stars > 1 }
  val oneStar = single.takeIf { stars == 1 }
  return manyStars ?: oneStar.orEmpty()
}

/**
 * The separator a segment keeps because more is coming (`glob.ts:236-244`).
 *
 * Dropped only when the next segment is a globstar and there is nothing after it, because the
 * globstar's own group already begins with one. The reference gives the case this prevents: a
 * pattern rooted at `some` must not match a folder called `something`.
 */
private fun tailSeparator(segments: List<String>, at: Int): String {
  if (at >= segments.lastIndex) return ""
  val nextIsTheLastGlobstar = segments[at + 1] == GLOBSTAR && at + 2 >= segments.size
  val separator = PATH.takeUnless { nextIsTheLastGlobstar }
  return separator.orEmpty()
}

/** One `/`-free segment, character by character - the inner loop of `parseRegExp` (`:150-232`). */
private fun segmentRegex(segment: String): String {
  val source = StringBuilder()
  var at = 0
  while (at < segment.length) {
    val char = segment[at]
    val special = char == '{' || char == '[' || char == '?' || char == '*'
    if (!special) {
      source.append(escapedForRegex(char))
      at++
      continue
    }
    at = appendSpecial(segment, at, source)
  }
  return source.toString()
}

/** One `{`, `[`, `?` or `*`, answered by the applier that owns it. */
private fun appendSpecial(segment: String, at: Int, source: StringBuilder): Int {
  val char = segment[at]
  if (char == '{') return appendBrace(segment, at, source)
  return appendBracketOrQuantifier(segment, at, source)
}

/** A bracket class, or the regex a `?`/`*` quantifier contributes. */
private fun appendBracketOrQuantifier(segment: String, at: Int, source: StringBuilder): Int {
  val char = segment[at]
  if (char == '[') return appendBracket(segment, at, source)
  val text = NO_PATH.takeIf { char == '?' } ?: starsRegex(1, isLast = false)
  source.append(text)
  return at + 1
}

/**
 * *"Converts {foo,bar} => [foo|bar]"* (`glob.ts:200-212`), each choice parsed as a pattern of its
 * own.
 *
 * **An unterminated brace swallows the rest of the segment**, which is what the reference's
 * `inBraces` state does rather than an accident of it: `braceVal` accumulates and nothing is ever
 * appended. A pattern being typed is unterminated for most of the time it is being typed, so this
 * is the ordinary case and not the exceptional one - the same reasoning `CompiledQuery.Invalid`
 * carries for a half-written regex.
 *
 * @return the index just past the closing brace, or the segment's end when there is none.
 */
private fun appendBrace(segment: String, at: Int, source: StringBuilder): Int {
  val close = segment.indexOf('}', at + 1)
  if (close < 0) return segment.length
  val choices = splitGlobAware(segment.substring(at + 1, close), ',')
  source.append(choices.joinToString(separator = "|", prefix = "(?:", postfix = ")") { globRegexOf(it) })
  return close + 1
}

/**
 * A character class (`glob.ts:214-220`), with the reference's three special cases inside it.
 *
 * Unterminated, it swallows the rest for the reason [appendBrace] gives.
 *
 * @return the index just past the closing bracket, or the segment's end when there is none.
 */
private fun appendBracket(segment: String, at: Int, source: StringBuilder): Int {
  val body = StringBuilder()
  var scan = at + 1
  while (scan < segment.length) {
    val char = segment[scan]
    // *"] is literally only allowed as first character in brackets to match it"*.
    if (char == ']' && body.isNotEmpty()) {
      source.append('[').append(body).append(']')
      return scan + 1
    }
    body.append(bracketChar(char, isFirst = body.isEmpty()))
    scan++
  }
  return segment.length
}

/**
 * One character inside `[…]` (`glob.ts:165-186`): the range operator kept as itself, a leading
 * negation normalised to `^`, a separator **dropped** - *"glob split matching is not allowed
 * within character ranges"*, per `glob(7)` - and everything else escaped.
 */
private fun bracketChar(char: Char, isFirst: Boolean): String {
  val negated = "^".takeIf { isFirst && (char == '^' || char == '!') }
  val separator = "".takeIf { char == '/' }
  return "-".takeIf { char == '-' } ?: negated ?: separator ?: escapedForRegex(char)
}

/**
 * `escapeRegExpCharacters` (`src/vs/base/common/strings.ts:89-91`), as the set it denotes.
 */
private fun escapedForRegex(char: Char): String = "\\$char".takeIf { char in REGEX_SPECIALS } ?: "$char"

private val REGEX_SPECIALS = "\\{}*+?|^$.[]()".toSet()

/** `GLOBSTAR`. */
private const val GLOBSTAR = "**"

/**
 * `PATH_REGEX` and `NO_PATH_REGEX`, narrowed to `/`: the reference accepts a backslash separator
 * because Windows produces one, and every path this app matches is workspace-relative POSIX.
 */
private const val PATH = "/"

private const val NO_PATH = "[^/]"
