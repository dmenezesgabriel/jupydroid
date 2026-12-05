package com.jupydroid.app.ui.shell

import com.jupydroid.app.ui.pluralOf

/**
 * The two sentences a workspace replace says - the one it asks and the one it reports.
 *
 * `buildReplaceAllConfirmationMessage` and `buildAfterReplaceAllMessage` (`searchView.ts:855-928`),
 * which between them hold **sixteen** string literals. Three substitutions vary across them and
 * nothing else does: the two plurals and whether a replacement was typed at all. The reference
 * spells every combination out because `nls.localize` needs a key per literal and a translator
 * needs each whole sentence - neither of which applies here, so what is transcribed is the
 * arithmetic and every one of the sixteen results is pinned by equality in `ReplaceAllMessagesTest`.
 *
 * **Not `resultCountMessage`'s neighbours by accident** (`SearchSidePanel.kt`): that one is the
 * same kind of transcription for the same reason, and *"1 results in 1 files"* is what the arm it
 * would be missing prints.
 */

/**
 * *"Replace 5 occurrences across 2 files with 'dog'?"* - asked before anything is written.
 *
 * The counts are the matches **on screen**, and that is the whole point: `replaceAll()` reads
 * `searchResult.count()` and `fileCount()` off the tree rather than re-running the query
 * (`searchView.ts:816-817`).
 *
 * **`truncateValue` is declined rather than transcribed** (`searchView.ts:889-899`). The reference
 * clamps a replacement of more than ten lines to ten and an ellipsis; the replace box here is
 * `singleLine = true` ([SearchReplaceRow]), so a replacement cannot hold a newline and the clamp
 * could never fire. Unreachable code is what `AGENTS.md` forbids, and a multi-line replace box is
 * what would bring it back.
 *
 * ```
 * replaceAllConfirmation(5, 2, "dog")   // "Replace 5 occurrences across 2 files with 'dog'?"
 * ```
 *
 * @param replaceValue empty for a **deletion**, where the reference drops the clause rather than
 *   quoting an empty string.
 */
fun replaceAllConfirmation(occurrences: Int, fileCount: Int, replaceValue: String): String =
  countedSentence("Replace", "?", occurrences, fileCount, replaceValue)

/**
 * *"Replaced 5 occurrences across 2 files with 'dog'."* - the same sentence, afterwards.
 *
 * Built from the same counts as the question and **before** the write starts
 * (`searchView.ts:820`), so the report cannot disagree with what was agreed to.
 *
 * ```
 * replaceAllReport(5, 2, "dog")   // "Replaced 5 occurrences across 2 files with 'dog'."
 * ```
 */
fun replaceAllReport(occurrences: Int, fileCount: Int, replaceValue: String): String =
  countedSentence("Replaced", ".", occurrences, fileCount, replaceValue)

/** The one sentence both are, with the tense and the punctuation handed in. */
private fun countedSentence(
  verb: String,
  ends: String,
  occurrences: Int,
  fileCount: Int,
  replaceValue: String,
): String {
  val occurrence = pluralOf(occurrences, "occurrence")
  val file = pluralOf(fileCount, "file")
  val with = replacementSuffix(replaceValue)
  return "$verb $occurrences $occurrence across $fileCount $file$with$ends"
}

/** The ` with 'dog'` the sentence carries, and nothing when no replacement was typed. */
private fun replacementSuffix(replaceValue: String): String {
  if (replaceValue.isEmpty()) return ""
  return " with '$replaceValue'"
}

/**
 * *"notes.py has changed in the meantime"* - one resource the walk's reading no longer matches.
 *
 * `_validateBeforePrepare`'s own `Error`, which is a template literal and not a localized string
 * (`bulkTextEdits.ts:216`) - so this is the sentence rather than a translation of it.
 *
 * **Drawn once per stale resource, where the reference draws it once.** `_validateBeforePrepare`
 * throws on the first mismatch it meets, so a reader is told about one file out of however many
 * moved on; `ReplaceOutcome.Refused` carries them all, for the reason its own docstring gives, and
 * repeating the reference's sentence per path says so without inventing a plural of it.
 *
 * ```
 * staleResourceMessage("notes.py")   // "notes.py has changed in the meantime"
 * ```
 */
fun staleResourceMessage(path: String): String = "$path has changed in the meantime"

/**
 * *"Could not undo 'Workspace Edit' across all files because changes were made to notes.py"*.
 *
 * `cannotWorkspaceUndoDueToChanges` (`undoRedoService.ts:864-867`) with both substitutions
 * resolved: `{0}` is the bulk edit's label, and a search replace passes none - `apply(edits, {
 * progress })` (`replaceService.ts:117`) - so it is `IBulkEditService`'s own default
 * (`bulkEditService.ts:152`). `{1}` is the impacted resources, joined the reference's way.
 *
 * ```
 * couldNotUndoMessage(listOf("notes.py"))
 * ```
 */
fun couldNotUndoMessage(paths: List<String>): String =
  "Could not undo '$WORKSPACE_EDIT' across all files because changes were made to ${paths.joinToString(", ")}"

/** `localize('workspaceEdit', "Workspace Edit")` - what a replace's undo entry is called. */
private const val WORKSPACE_EDIT = "Workspace Edit"
