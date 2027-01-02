package com.jupydroid.app

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember

/**
 * The four holders the shell keeps for the documents it shows, which a test can read or replace:
 * what an open document publishes for the side panel, and where every open document is reached by
 * path.
 *
 * Remembered by the shell rather than owned by [AppContainer], and the lifetime is the argument: a
 * process-scoped holder would survive a rotation still carrying a jump closed over a disposed
 * composition's `LazyListState`. [rememberDocumentSeams] is the one place they are made.
 *
 * ```
 * MainNavigation(appContainer, seams = rememberDocumentSeams(outline = outline))
 * ```
 */
data class DocumentSeams(
  /** Where the open document publishes its structure for the shell's side panel to draw. */
  val outline: OpenDocumentOutline,
  /** [outline]'s own seam, crossed for the debugger's side panel - see [OpenDebugStack]. */
  val debugPanel: OpenDebugStack,
  /** [outline]'s own seam, crossed for a contributed panel - see [OpenNotebookCells]. */
  val notebookCells: OpenNotebookCells,
  /**
   * Where every open document is reached by path, for something that is not its own screen - today,
   * the search panel's replace.
   *
   * Retained by the activity, as the documents it holds are - see [RetainedOpenDocuments].
   */
  val openDocuments: OpenDocuments,
)

/**
 * The shell's [DocumentSeams], each one remembered unless a caller hands in its own - a test hands in
 * the one it reads.
 */
@Composable
fun rememberDocumentSeams(
  outline: OpenDocumentOutline = remember { OpenDocumentOutline() },
  debugPanel: OpenDebugStack = remember { OpenDebugStack() },
  notebookCells: OpenNotebookCells = remember { OpenNotebookCells() },
  openDocuments: OpenDocuments = rememberRetainedOpenDocuments(),
): DocumentSeams = DocumentSeams(outline, debugPanel, notebookCells, openDocuments)
