package com.jupydroid.app.ui.spaces

import com.jupydroid.app.domain.model.SpaceConfig

/** What a Chat no-harness request still has to do on the Spaces home. */
internal sealed interface SpaceSettingsStep {
  /** Wait for the running Stop to settle before deciding the next step. */
  data object Wait : SpaceSettingsStep

  /** The requested Space is gone, or its Stop failed; drop the request. */
  data object Done : SpaceSettingsStep

  /** Stop the running Space the confirmation accepted, before Settings opens. */
  data class Stop(val spaceId: String) : SpaceSettingsStep

  /** Open this stopped Space's Settings at Harnesses. */
  data class Open(val space: SpaceConfig) : SpaceSettingsStep
}

/**
 * The one step a pending [requested] Settings ask takes against [state], or [SpaceSettingsStep.Wait]
 * while it waits for the Stop to settle. [stopAttempted] keeps one refused Stop from looping.
 */
internal fun requestedSpaceSettingsStep(
  requested: String?,
  state: SpacesPanelState,
  running: Set<String>,
  stopAttempted: Boolean,
): SpaceSettingsStep = when (requested == null || state.busy) {
  true -> SpaceSettingsStep.Wait
  false -> resolvedSpaceSettingsStep(requested, state, running, stopAttempted)
}

private fun resolvedSpaceSettingsStep(
  requested: String,
  state: SpacesPanelState,
  running: Set<String>,
  stopAttempted: Boolean,
): SpaceSettingsStep {
  val spaces = state.spaces
  val space = spaces.firstOrNull { it.id == requested }
  if (space == null) {
    return when (spaces.isEmpty()) {
      true -> SpaceSettingsStep.Wait
      false -> SpaceSettingsStep.Done
    }
  }
  return spaceSettingsStep(space, state, running, stopAttempted)
}

private fun spaceSettingsStep(
  space: SpaceConfig,
  state: SpacesPanelState,
  running: Set<String>,
  stopAttempted: Boolean,
): SpaceSettingsStep = when (space.id in running) {
  false -> SpaceSettingsStep.Open(space)
  true -> runningSpaceSettingsStep(space, state, stopAttempted)
}

private fun runningSpaceSettingsStep(
  space: SpaceConfig,
  state: SpacesPanelState,
  stopAttempted: Boolean,
): SpaceSettingsStep = when (stopAttempted) {
  false -> SpaceSettingsStep.Stop(space.id)
  true -> when (state.failure != null) {
    true -> SpaceSettingsStep.Done
    false -> SpaceSettingsStep.Wait
  }
}
