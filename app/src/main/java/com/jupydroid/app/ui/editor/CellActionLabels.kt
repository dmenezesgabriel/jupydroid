package com.jupydroid.app.ui.editor

/**
 * The label a row takes in the state it is in.
 *
 * JupyterLab's `trans._n(one, many, count)` is the plural half of this: `'Move Cell Up'` and
 * `'Move Cells Up'` are one command's two labels, chosen by how many cells are marked
 * (`packages/notebook-extension/src/index.ts:3733`). The two fold rows in the same menu flip on a
 * Boolean that is not a count - `notebook:collapse-cell-output` and `:expand-cell-output` are two
 * commands (`packages/cell-toolbar/src/index.ts`) - so both shapes choose with one call rather than
 * one `if` per row.
 *
 * ```
 * rowLabel(several, whenFalse = "Move up", whenTrue = "Move cells up")  // "Move cells up"
 * ```
 *
 * A sibling of [cellActionItems] rather than a member of it: that file is at detekt's
 * `TooManyFunctions` cap, the same reason it was split out of [CellActions].
 */
internal fun rowLabel(state: Boolean, whenFalse: String, whenTrue: String): String = when (state) {
  false -> whenFalse
  true -> whenTrue
}
