package com.jupydroid.app.ui.editor

import androidx.compose.runtime.Immutable

/**
 * What a document's workspace links ask their caller: opening a document, browsing to a folder, and
 * landing on a `#heading`.
 *
 * [WorkspaceLinksFollowed] took these three acts beside its snackbar and its content. They travel as
 * one value because the screen that owns the document already holds the lambdas (ADR-0240).
 *
 * The heading act defaults to a miss: a Console has no headings, so every `#heading` link there is
 * one, and the default is one value so two Console wirings compare equal.
 *
 * ```
 * WorkspaceLinkAsks(openDocument = { path -> … }, onGoToFolder = { path -> … })
 * ```
 */
@Immutable
data class WorkspaceLinkAsks(
  val openDocument: (String) -> Unit,
  val onGoToFolder: (String) -> Unit,
  /** Answers whether the document has the heading [fragment]; the caller says so on a miss. */
  val jumpToHeadingAnchor: (fragment: String) -> Boolean = { false },
)
