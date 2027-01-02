package com.jupydroid.app.ui.spaces

/**
 * The five view models the Spaces home screen is handed, as one value.
 *
 * [SpacesHomeScreen] keeps them injectable for a test that drives one itself, while collecting
 * them into one parameter beside the setup, the act and the modifier (ADR-0245, ADR-0241). They
 * are ViewModels, mutable objects the compiler treats as dynamic, so this holder carries no
 * `@Immutable` promise.
 *
 * ```
 * SpacesHomeScreen(setup = …, onOpen = { … }, models = SpacesHomeViewModels(viewModel = model, …))
 * ```
 */
data class SpacesHomeViewModels(
  /** The Spaces list, row acts and open Settings dialog state. */
  val viewModel: SpacesViewModel,
  /** The Chat harnesses catalog section, keyed `space-harnesses`. */
  val harnessesViewModel: CatalogInstallsViewModel,
  /** The terminal shells catalog section, keyed `space-shells`. */
  val shellsViewModel: CatalogInstallsViewModel,
  /** The terminal tools catalog section, keyed `space-tools`. */
  val toolsViewModel: CatalogInstallsViewModel,
  /** What an image replacement still has to re-add, keyed `space-pending-restore`. */
  val pendingRestoreViewModel: PendingRestoreViewModel,
)
