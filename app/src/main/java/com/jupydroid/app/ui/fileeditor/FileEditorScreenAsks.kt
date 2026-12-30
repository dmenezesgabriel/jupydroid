package com.jupydroid.app.ui.fileeditor

import androidx.compose.runtime.Immutable

/**
 * What one plain-file entry asks of the shell: the four acts that leave the screen, as one value.
 *
 * [FileEditorScreen] took these beside its dependency set. They are a value of their own rather than
 * part of [FileEditorScreenSetup] because the two change for different reasons - a port the file is
 * read through is not an act the tab strip above it answers (ADR-0245, ADR-0246, ADR-0241).
 *
 * **Values only, and every act a caller already holds**, so two wirings of one entry compare equal.
 * The three with a default are the ones a caller may leave unwired, and the default is one value,
 * as the notebook screen's own asks are.
 *
 * ```
 * FileEditorScreen(asks = FileEditorScreenAsks(onBack = { backStack.remove(file) }), setup = …)
 * ```
 */
@Immutable
data class FileEditorScreenAsks(
  /**
   * `fileeditor:close`'s effect - pops this entry. The gate in the screen asks first when dirty;
   * who draws the affordance is the tab strip's own business (✕, or the arrow below two panes).
   */
  val onBack: () -> Unit,
  /**
   * A breadcrumb segment was tapped: browse that folder (`""` is the workspace root).
   *
   * The same door the notebook has, wired to the same lambda in `Navigation.kt` rather than a
   * second copy of it - the browser is a different `NavEntry`, so which half of the shell has to
   * move differs by layout and neither document should know that.
   */
  val onGoToFolder: (String) -> Unit = {},
  /** Consumed once, the way `browseRequest` is - see [FileEditorScreenSetup.reveal]'s effect. */
  val onRevealHandled: () -> Unit = {},
  /**
   * This file moved - the notebook editor's `onNotebookMoved` counterpart, since the key keeps the
   * path it was opened with and a rename moves the file underneath it. Reported up rather than into
   * the key, so the tab strip and the browser's open-row marking can read where it lives now.
   */
  val onFileMoved: (String) -> Unit = {},
)
