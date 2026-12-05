package com.jupydroid.app.ui

/**
 * The form of [singular] English uses for [count]: the singular for one, [plural] otherwise.
 *
 * **This is the one place the rule is written.** Five sites spelled it out with `if (count == 1)`
 * before - the search panel's result and file counts, the replace confirmation and report, and a
 * result row's match count - and the sentences themselves stay pinned whole where they are
 * (`ReplaceAllMessagesTest`, `SearchSidePanelTest`).
 *
 * ```
 * pluralOf(1, "file")                       // "file"
 * pluralOf(3, "file")                       // "files"
 * pluralOf(2, "match", plural = "matches")  // "matches"
 * ```
 */
internal fun pluralOf(count: Int, singular: String, plural: String = "${singular}s"): String =
  singular.takeIf { count == 1 } ?: plural
