package com.jupydroid.app.ui.editor

/**
 * What a run tells the document it owes: [checkpoint] writes a finished run back, and
 * [noteEdited] marks an edit that needs the debounced save.
 *
 * [checkpoint] writes a finished run back, or marks it owed under `autosave: false`; this only
 * says a run has something to commit. [noteEdited] is what a chord's document edit owes - the
 * debounced save, since the insert's own run may be a markdown-only claim whose checkpoint never
 * fires. See [NotebookKernelBindings.noteEdited].
 *
 * ```
 * NotebookRunPersistence(checkpoint = { bindings.checkpoint() }, noteEdited = { bindings.noteEdited() })
 * ```
 */
internal class NotebookRunPersistence(val checkpoint: suspend () -> Unit, val noteEdited: () -> Unit)
