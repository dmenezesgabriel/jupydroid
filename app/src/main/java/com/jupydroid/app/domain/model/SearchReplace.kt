package com.jupydroid.app.domain.model

/**
 * What one match becomes when it is replaced.
 *
 * Two steps, in the order both of the reference's call sites use them
 * (`packages/codemirror/src/searchprovider.ts:344-352` and `:412-422`):
 *
 * ```
 * const substitutedText = options?.regularExpression ? match.text.replace(query, newText) : newText;
 * const insertText = options?.preserveCase ? preserveCase(match.text, substitutedText) : substitutedText;
 * ```
 *
 * So a group reference works only under the regex option, and preserving case is applied to
 * whatever the substitution produced rather than to what was typed.
 *
 * Beside [SearchQuery] in `domain/model`, because it is a rule *about* a [SearchQuery] and the two
 * are read together. **Its only caller today is the notebook's find bar**, in `ui/editor`, and that
 * is said plainly rather than left to look like a shared home earning its keep: it moved here so
 * `DiskWorkspaceSearcher` could substitute across a workspace, and a later step took that
 * replace off the port again once the reference showed replace goes through the editor-model stack
 * rather than the filesystem (see `WorkspaceSearcher`). Public for the one cross-package caller.
 *
 * ```
 * replacementFor("CAT", "dog", SearchQuery("cat"), preserveCase = true)   // "DOG"
 * ```
 */
fun replacementFor(matched: String, replaceText: String, query: SearchQuery, preserveCase: Boolean): String {
  val regexReplacement = replaceText.takeIf { !query.useRegex } ?: matched.substituted(replaceText, query)
  val substituted = regexReplacement.takeIf { query.useRegex } ?: replaceText
  val cased = substituted.inTheCaseOf(matched)
  return cased.takeIf { preserveCase } ?: substituted
}

/**
 * `match.text.replace(this.query!, newText)`, with the one difference between the two languages
 * handled rather than inherited.
 *
 * **Kotlin's `Regex.replace` throws on a group reference that does not exist; JavaScript's
 * `String.prototype.replace` leaves it as the characters it is.** A replacement being typed names a
 * group that is not there yet for most of the time it is being typed, so a literal fallback is what
 * keeps the reference's behaviour rather than a crash. Same reasoning as
 * [CompiledQuery.Invalid]: half-typed input is the ordinary case, not the exceptional one.
 */
private fun String.substituted(replaceText: String, query: SearchQuery): String =
  when (val compiled = query.compile()) {
    is CompiledQuery.Matching -> runCatching { compiled.regex.replace(this, replaceText) }.getOrDefault(replaceText)
    CompiledQuery.Empty, is CompiledQuery.Invalid -> replaceText
  }

/**
 * `SearchProvider.preserveCase` (`packages/documentsearch/src/searchprovider.ts:176-198`), and the
 * third arm is the one a guess gets wrong: sentence case lowercases the **rest** of the word
 * (`first.toUpperCase() + suffix.join('').toLowerCase()`), so `Cat` -> `dOG` gives `Dog`.
 */
private fun String.inTheCaseOf(matched: String): String = uppercase().takeIf { matched == matched.uppercase() }
  ?: lowercase().takeIf { matched == matched.lowercase() }
  ?: sentenceCase().takeIf { matched == matched.sentenceCase() }
  ?: this

/** `toSentenceCase` - the first character up and everything after it down. */
private fun String.sentenceCase(): String {
  if (isEmpty()) return this
  return first().uppercase() + drop(1).lowercase()
}
