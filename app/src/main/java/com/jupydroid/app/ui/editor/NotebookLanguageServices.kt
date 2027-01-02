package com.jupydroid.app.ui.editor

/**
 * The six language-server asks [NotebookAsks] exposes: completion, hover, signature help,
 * definition, formatting and rename.
 *
 * ```
 * NotebookAsks(uiState, NotebookLanguageServices(completion, hover, signatureHelp, definition, format, rename))
 * ```
 */
class NotebookLanguageServices(
  val completion: NotebookCompletion,
  val hover: NotebookHover,
  val signatureHelp: NotebookSignatureHelp,
  val definition: NotebookDefinition,
  val format: NotebookFormat,
  val rename: NotebookRename,
)
