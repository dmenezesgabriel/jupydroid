package com.jupydroid.app.syntax

/** A bracket and its partner, as offsets into the source they were found in. */
data class BracketPair(val open: Int, val close: Int)

/**
 * The bracket the cursor is touching and the one that closes it, or null when it touches none
 * or the partner is missing.
 *
 * Takes the [spans] the highlighter already produced rather than lexing again, and that is what
 * keeps `print("(")` down to one pair: a bracket inside a string or a comment is punctuation,
 * not structure. An f-string interpolation is deliberately *not* string - see [PythonSyntax] -
 * so brackets inside one still count.
 *
 * ```
 * bracketPairAround("f(x)", cursor = 4, spans = PythonSyntax().spansOf("f(x)"))  // (1, 3)
 * ```
 */
fun bracketPairAround(source: String, cursor: Int, spans: List<SyntaxSpan>): BracketPair? {
  val literal = literalMask(source.length, spans)
  // Behind the cursor first: that is the bracket just typed, and the one editors highlight.
  return pairAt(source, cursor - 1, literal) ?: pairAt(source, cursor, literal)
}

private fun pairAt(source: String, at: Int, literal: BooleanArray): BracketPair? {
  if (at !in source.indices || literal[at]) return null
  val here = source[at]
  return closingPairAt(source, at, here, literal) ?: openingPairAt(source, at, here, literal)
}

/** The bracket behind the cursor closes: walk forward to its partner. */
private fun closingPairAt(source: String, at: Int, here: Char, literal: BooleanArray): BracketPair? {
  val partner = CLOSER_OF[here]
  if (partner == null) return null
  val found = partnerOf(source, at..source.lastIndex, here, partner, literal)
  return found?.let { BracketPair(open = at, close = it) }
}

/** The bracket behind the cursor opens: walk back to its partner. */
private fun openingPairAt(source: String, at: Int, here: Char, literal: BooleanArray): BracketPair? {
  val partner = OPENER_OF[here]
  if (partner == null) return null
  val found = partnerOf(source, at downTo 0, here, partner, literal)
  return found?.let { BracketPair(open = it, close = at) }
}

/**
 * Walks [scan] counting depth, so a partner is only the one at the same nesting level. Starts on
 * the bracket itself, which is what takes the count from 0 to 1.
 */
private fun partnerOf(source: String, scan: IntProgression, same: Char, partner: Char, literal: BooleanArray): Int? {
  var depth = 0
  for (i in scan) {
    if (literal[i]) continue
    if (source[i] == same) depth++
    if (source[i] == partner && --depth == 0) return i
  }
  return null
}

/**
 * Is [cursor] inside a `(` that no `)` has closed yet - the shape that makes a signature-help
 * ask worth a round trip: VS Code's `parameterHintsModel` asks at the
 * caret inside the call's parens, and it is the server that answers whether the callee has a
 * signature, so a grouping `(` counts too.
 *
 * Backward depth counting over the same [literalMask] as [bracketPairAround]: `f(")", arg|`
 * is inside, because the string's `)` closes nothing real.
 */
fun insideUnclosedParen(source: String, cursor: Int, spans: List<SyntaxSpan>): Boolean {
  if (cursor !in 0..source.length) return false
  val literal = literalMask(source.length, spans)
  var depth = 0
  // The first `(` at depth 0 walking back is the unclosed call - `inside` only ever turns
  // on, so the scan can keep the rest of the prefix without that changing the answer.
  var inside = false
  for (i in cursor - 1 downTo 0) {
    if (literal[i]) continue
    when (source[i]) {
      ')' -> depth++
      '(' -> {
        inside = inside || depth == 0
        depth = (depth - 1).coerceAtLeast(0)
      }
    }
  }
  return inside
}

/** Which offsets are inside a string or a comment, and so hold punctuation rather than structure. */
private fun literalMask(length: Int, spans: List<SyntaxSpan>): BooleanArray {
  val mask = BooleanArray(length)
  spans.filter { it.kind == SyntaxKind.STRING || it.kind == SyntaxKind.COMMENT }
    .forEach { span -> for (i in span.start..<minOf(span.end, length)) mask[i] = true }
  return mask
}

private val CLOSER_OF = mapOf('(' to ')', '[' to ']', '{' to '}')
private val OPENER_OF = CLOSER_OF.entries.associate { (open, close) -> close to open }
