package com.jupydroid.app.ui.editor

import androidx.compose.runtime.Immutable
import com.jupydroid.app.domain.model.KernelPickGroup

/**
 * What the kernel picker dialog draws: the grouped options, the document it chooses for, whether
 * a kernel is bound and the kernel's display name, as one value.
 *
 * [KernelPickerDialog] took six parameters - these four readings and its two acts - and the
 * readings travel as this value while the acts stay parameters (ADR-0239).
 *
 * ```
 * KernelPickerDialog(reading = KernelPickerReading(groups = groups, notebookTitle = state.title), …)
 * ```
 */
@Immutable
internal data class KernelPickerReading(
  /** The kernel groups and their radio rows, in the order the dialog lists them. */
  val groups: List<KernelPickGroup>,
  /** `sessionContext.name` - the file the session answers for, in the dialog's label line. */
  val notebookTitle: String,
  /** `sessionContext.hasNoKernel` - relabels the cancel button with the kernel name shown. */
  val noKernel: Boolean,
  /** The bound kernel's display name, or the no-kernel label when unbound. */
  val kernelDisplayName: String,
)
