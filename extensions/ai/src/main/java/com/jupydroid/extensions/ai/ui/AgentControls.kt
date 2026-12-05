package com.jupydroid.extensions.ai.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.layout.SubcomposeLayout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.jupydroid.extension.api.FocusRingTextButton
import com.jupydroid.extension.api.glyphBesideText
import com.jupydroid.extensions.ai.domain.AgentChat
import com.jupydroid.extensions.ai.domain.AgentPick
import com.jupydroid.extensions.ai.domain.ChatTranscript

/**
 * Which agent answers the next question, and with what ([chatControls]): a chip each while their whole names
 * fit beside Send, else one chip naming the model that opens them all ([ControlsChip]), as VS Code folds its
 * pickers into one on a phone (vscode@3f3380c
 * `src/vs/workbench/contrib/chat/browser/widget/input/chatPhoneInputPresenter.ts`).
 *
 * ```
 * AgentControls(transcript, pick) { pick = it }
 * ```
 *
 * @param pick what was picked for the next question; what it leaves out keeps the chat's and the agent's.
 */
@Composable
internal fun AgentControls(transcript: ChatTranscript, pick: AgentPick, onPick: (AgentPick) -> Unit) {
  val controls = chatControls(transcript, pick, onPick)
  if (controls.isEmpty()) return
  ChipRow(chips = { controls.forEach { AgentChoiceChip(it) } }, folded = { ControlsChip(controls) })
}

/**
 * [chips] side by side at the width their names need, centred on the row's height, while they fit; else
 * [folded] alone, so no chip is ever cut. A weighted `Row` held each chip to an equal part of the row, so a
 * long name was cut beside room the others left. jupyter-ai and VS Code keep a control whole while it fits
 * (jupyter-ai-persona-manager@d5ed04b `src/persona-controls.tsx`, `ControlsRow`; vscode@3f3380c
 * `src/vs/workbench/contrib/chat/browser/widget/input/chatInputPickerResponsiveLayout.ts`).
 *
 * Fixes: 714399219c40 ("feat(ai): a mode chip beside the model chip names opencode's mode and picks the
 * next question's")
 */
@Composable
private fun ChipRow(chips: @Composable () -> Unit, folded: @Composable () -> Unit) {
  SubcomposeLayout { constraints ->
    // Measured, never placed, and kept out of the semantics tree: an unplaced chip still answers a screen
    // reader and a test.
    val whole = subcompose(ChipRowSlot.Measured) { MeasuredRow(chips) }.single()
    val fits = whole.maxIntrinsicWidth(constraints.maxHeight) <= constraints.maxWidth
    val shown = when (fits) {
      true -> subcompose(ChipRowSlot.Separate, chips)
      false -> subcompose(ChipRowSlot.Folded, folded)
    }
    val placeables = shown.map { it.measure(constraints.copy(minWidth = 0, minHeight = 0)) }
    val height = placeables.maxOfOrNull { it.height } ?: 0
    layout(placeables.sumOf { it.width }, height) { placeRow(placeables, height) }
  }
}

/** The chips at the width their names ask for, composed only to be measured. */
@Composable
private fun MeasuredRow(chips: @Composable () -> Unit) {
  Row(Modifier.clearAndSetSemantics {}) { chips() }
}

/** [placeables] end to end, each centred on the row's [height]. */
private fun Placeable.PlacementScope.placeRow(placeables: List<Placeable>, height: Int) {
  var left = 0
  placeables.forEach { chip ->
    chip.placeRelative(left, (height - chip.height) / 2)
    left += chip.width
  }
}

/** What [ChipRow] composes: the chips to measure, then the chips or the one chip they fold into, to draw. */
private enum class ChipRowSlot { Measured, Separate, Folded }

/**
 * The agent [open] asks with [pick], told to [chat] whenever it changes and again on every opening: a chat
 * opened again shows nobody's state until it is told whose. Null while the chat is not open, or asks no one.
 */
@Composable
internal fun selectedAgent(
  chat: AgentChat,
  open: ChatTranscript?,
  pick: AgentPick,
  attempt: (suspend () -> Unit) -> Unit,
): String? {
  val agent = open?.let(pick::agentIn)
  LaunchedEffect(open != null, agent) { agent?.let { chosen -> tellTheChat(chat, chosen, attempt) } }
  return agent
}

/** Tells [chat] that [agent] answers, through the caller's [attempt] so a refusal is shown as one. */
private fun tellTheChat(chat: AgentChat, agent: String, attempt: (suspend () -> Unit) -> Unit) {
  attempt { chat.select(agent) }
}

/** The size of Material's `Icon`, from which a chip's arrow grows with the name beside it. */
private val CHIP_ARROW = 24.dp

/** A toolbar chip reading [name], ellipsized when the row is narrower, with the arrow that says it opens. */
@Composable
internal fun ChipButton(name: String, modifier: Modifier, onClick: () -> Unit) {
  val arrow = LocalDensity.current.glyphBesideText(CHIP_ARROW, MaterialTheme.typography.labelLarge.fontSize)
  FocusRingTextButton(onClick = onClick, modifier = modifier) {
    // Weighted, so a long name ellipsizes rather than pushing the arrow out of the button.
    Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
    Icon(
      Icons.Filled.ArrowDropDown,
      contentDescription = null,
      modifier = Modifier.size(arrow).testTag("chat-chip-arrow"),
    )
  }
}

/**
 * How tall a chip's list may grow: jupyter-ai holds its list to `60vh` (jupyter-ai-persona-manager@d5ed04b
 * `style/base.css`). Read by the chip, not in the menu: the menu is a popup window of its own.
 */
@Composable
internal fun tallestList(): Dp = with(LocalDensity.current) {
  (LocalWindowInfo.current.containerSize.height * TALLEST_LIST_SHARE).toDp()
}

/** The share of the window's height a chip's list may take, as jupyter-ai's `60vh`. */
private const val TALLEST_LIST_SHARE = 0.6f
