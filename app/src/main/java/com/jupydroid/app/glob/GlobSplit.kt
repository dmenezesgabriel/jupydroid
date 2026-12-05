package com.jupydroid.app.glob

/**
 * `splitGlobAware` (`glob.ts:66-108`) - split on [splitChar], except where it is enclosed.
 *
 * What makes it aware: the `,` in `*.{py,txt}` separates two choices and the `,` between two
 * patterns separates two patterns, and only the nesting tells them apart.
 *
 * ```
 * splitGlobAware("*.{py,txt}, notes.md", ',')   // ["*.{py,txt}", " notes.md"]
 * ```
 */
internal fun splitGlobAware(pattern: String, splitChar: Char): List<String> {
  if (pattern.isEmpty()) return emptyList()
  val segments = mutableListOf<String>()
  val current = StringBuilder()
  val nesting = GlobNesting()
  for (char in pattern) {
    if (char == splitChar && nesting.isSplittable) {
      segments += current.toString()
      current.clear()
      continue
    }
    nesting.saw(char)
    current.append(char)
  }
  // *"Tail"* - and an empty one is dropped, so a trailing separator adds no segment.
  if (current.isNotEmpty()) segments += current.toString()
  return segments
}

/**
 * The reference's `inBraces` and `inBrackets` as the one question they answer.
 *
 * **Two independent flags, not one enclosing character**, and that is deliberate: `{a],b}` leaves
 * `inBraces` set in the reference, so its `,` is still protected. Collapsing them into a single
 * "what am I inside" would unprotect it, which is a divergence on exactly the malformed input a
 * pattern is while it is being typed.
 */
private class GlobNesting {
  private var inBraces = false
  private var inBrackets = false

  val isSplittable: Boolean get() = !inBraces && !inBrackets

  fun saw(char: Char) {
    when (char) {
      '{' -> inBraces = true
      '}' -> inBraces = false
      '[' -> inBrackets = true
      ']' -> inBrackets = false
    }
  }
}
