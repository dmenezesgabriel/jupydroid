package com.jupydroid.app.ui.spaces

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.text.input.KeyboardType
import com.jupydroid.app.domain.model.CatalogEntry
import com.jupydroid.app.domain.model.EditorSettings
import com.jupydroid.app.domain.model.IDLE_SHUTDOWN_MINUTES_RANGE
import com.jupydroid.app.domain.model.SpaceSettings
import com.jupydroid.app.domain.model.THREAD_CAP_RANGE
import com.jupydroid.app.syntax.ShellSyntax
import com.jupydroid.app.theme.Spacing
import com.jupydroid.app.ui.editor.CellFieldAsks
import com.jupydroid.app.ui.editor.CodeCellField
import com.jupydroid.app.ui.editor.CodeFieldReading
import com.jupydroid.app.ui.editor.NO_TYPING
import com.jupydroid.app.ui.editor.cellEditorBox
import com.jupydroid.extension.api.FocusRingTextButton
import com.jupydroid.extension.api.MarginedAlertDialog

/** The idle-shutdown field's tag, for a test and - as a resource id - for a Maestro flow. */
const val IDLE_SHUTDOWN_FIELD_TAG = "space-idle-shutdown-field"

/** The thread-cap field's tag, for a test and - as a resource id - for a Maestro flow. */
const val THREAD_CAP_FIELD_TAG = "space-thread-cap-field"

/** The startup-script field's tag, for a test and - as a resource id - for a Maestro flow. */
const val STARTUP_SCRIPT_FIELD_TAG = "space-startup-script-field"

/** The startup script's name: its heading, and what a screen reader calls the field under it. */
internal const val STARTUP_SCRIPT_NAME = "Startup script"

/** The dialog's accept button. */
internal const val SAVE_SETTINGS = "Save"

/** The Space's two install catalogs, each drawn only while its probe has answered. */
@Composable
private fun CatalogSettingsSections(
  restorePending: PendingRestoreState,
  harnesses: CatalogInstallsState?,
  onHarnessInstall: (CatalogEntry) -> Unit,
  shells: CatalogInstallsState?,
  onShellInstall: (CatalogEntry) -> Unit,
  harnessesModifier: Modifier = Modifier,
) {
  PendingRestoreLine(restorePending)
  if (harnesses != null) {
    Box(harnessesModifier) {
      CatalogInstallsSection("Harnesses", SPACE_HARNESSES_TAG, harnesses, onHarnessInstall)
    }
  }
  if (shells != null) CatalogInstallsSection("Shells", SPACE_SHELLS_TAG, shells, onShellInstall)
}

/** The Tools section, drawn only while its probe has answered. */
@Composable
private fun CatalogToolsSection(tools: CatalogInstallsState?, onToolInstall: (CatalogEntry) -> Unit) {
  if (tools != null) CatalogInstallsSection("Tools", SPACE_TOOLS_TAG, tools, onToolInstall)
}

/**
 * Edits one stopped Space's [SpaceSettings], opened from its row's Settings on the home.
 *
 * A dialog, as Rename and Delete are, rather than Winlator's detail screen
 * (`winlator@fb66541 app/src/main/java/com/winlator/ContainerDetailFragment.java`): it is reached
 * from the same row and changes the same record. **Save is held for any value the port would
 * refuse** - [IDLE_SHUTDOWN_MINUTES_RANGE] and [THREAD_CAP_RANGE] are the port's own ranges and
 * [refusals] the port's own variable rules, so the two cannot disagree - and what it hands
 * [SpaceSettingsDialogAsks.onSave] is the reading's Space settings with the edited fields changed.
 * The `environments` are what the Space's workspace holds, null while they are being read;
 * Register on one hands its path to [SpaceSettingsDialogAsks.onRegister], which acts at once
 * rather than on Save, since it writes a spec rather than a setting. The `kernelChoices` are the
 * kernelspecs on the Space's disk, null while being read, and the default kernel is picked among
 * them. `refusal` is the last refusal Settings' own acts met. `harnesses` is the harnesses
 * section's live state, null where the surface has no `SpaceShell` to probe with;
 * [SpaceSettingsDialogAsks.onHarnessInstall] hands a catalog harness to
 * `CatalogInstallsViewModel.install`. `shellChoices` are the catalog shells the shells probe
 * answered Installed for, null while they are read, and the terminal shell is picked among them;
 * `shells` is the shells section's own live state, and [SpaceSettingsDialogAsks.onShellInstall]
 * hands a catalog shell to the same port's `install`. `tools` is the terminal tools section's live
 * state, and [SpaceSettingsDialogAsks.onToolInstall] hands a catalog tool to the same port's
 * `install`. `restorePending` is what an image replacement still has to re-add, drawn once above
 * the install sections.
 *
 * ```
 * SpaceSettingsDialog(
 *   reading = SpaceSettingsDialogReading(space = space, environments = state.environments),
 *   asks = SpaceSettingsDialogAsks(onSave = { viewModel.configure(space.id, it) }, onDismiss = { editing = null }),
 * )
 * ```
 */
@Composable
fun SpaceSettingsDialog(reading: SpaceSettingsDialogReading, asks: SpaceSettingsDialogAsks) {
  val space = reading.space
  val environments = reading.environments
  val kernelChoices = reading.kernelChoices
  val onSave = asks.onSave
  val onDismiss = asks.onDismiss
  val onRegister = asks.onRegister
  val refusal = reading.refusal
  val harnesses = reading.harnesses
  val onHarnessInstall = asks.onHarnessInstall
  val shellChoices = reading.shellChoices
  val shells = reading.shells
  val onShellInstall = asks.onShellInstall
  val tools = reading.tools
  val onToolInstall = asks.onToolInstall
  val restorePending = reading.restorePending
  val startAtHarnesses = reading.startAtHarnesses
  var idleText by remember(space) { mutableStateOf(space.settings.idleShutdownMinutes.toString()) }
  var capText by remember(space) { mutableStateOf(space.settings.threadCap?.toString().orEmpty()) }
  var variableRows by remember(space) { mutableStateOf(variableRowsOf(space.settings.environmentVariables)) }
  val script = remember(space) { TextFieldState(space.settings.startupScript) }
  val settings = space.settings
  var defaultKernel by remember(space) { mutableStateOf(space.settings.defaultKernel) }
  var defaultShell by remember(space) { mutableStateOf(space.settings.terminalShell) }
  val idleMinutes = idleText.trim().toIntOrNull()?.takeIf { it in IDLE_SHUTDOWN_MINUTES_RANGE }
  val threadCap = threadCapOf(capText)
  val savable = idleMinutes?.takeIf { threadCap.isSuccess && variableRows.refusals().all { it == null } }
  // Named at this level: inside the dialog's content block each of these sat three levels down
  // (`principle-flat-methods`).
  val onIdleChanged: (String) -> Unit = { idleText = it }
  val onCapChanged: (String) -> Unit = { capText = it }
  val onVariablesChanged: (List<SpaceVariableRow>) -> Unit = { variableRows = it }
  val onKernelPick: (String) -> Unit = { defaultKernel = it }
  val onShellPick: (String) -> Unit = { defaultShell = it }
  val harnessesReveal = remember { BringIntoViewRequester() }
  var harnessesPlaced by remember { mutableStateOf(false) }
  LaunchedEffect(startAtHarnesses, harnessesPlaced) {
    if (!startAtHarnesses || !harnessesPlaced) return@LaunchedEffect
    harnessesReveal.bringIntoView()
  }
  val harnessesRequester = Modifier.bringIntoViewRequester(harnessesReveal)
  val harnessesModifier = harnessesRequester.onGloballyPositioned {
    val placed = it.size
    if (placed.height > 0) harnessesPlaced = true
  }
  val confirmSave: () -> Unit = {
    savable?.let { minutes ->
      onSave(
        settings.copy(
          idleShutdownMinutes = minutes,
          environmentVariables = variableRows.toVariables(),
          threadCap = threadCap.getOrNull(),
          startupScript = script.text.toString(),
          defaultKernel = defaultKernel,
          terminalShell = defaultShell,
        ),
      )
    }
  }
  MarginedAlertDialog(
    onDismissRequest = onDismiss,
    title = { Text("Settings · ${space.name} (${space.id})") },
    text = {
      Column(Modifier.verticalScroll(rememberScrollState())) {
        SettingsNumberField(idleText, idleMinutes == null, IDLE_SHUTDOWN_LABEL, onChange = onIdleChanged)
        SettingsNumberField(capText, threadCap.isFailure, THREAD_CAP_LABEL, onChange = onCapChanged)
        SpaceVariablesEditor(variableRows, onRowsChange = onVariablesChanged)
        StartupScriptField(script)
        SpaceDefaultKernelField(kernelChoices, selected = defaultKernel, onPick = onKernelPick)
        SpaceDefaultShellField(shellChoices, selected = defaultShell, onPick = onShellPick)
        SpaceEnvironmentsSection(environments, onRegister, refusal)
        CatalogSettingsSections(
          restorePending,
          harnesses,
          onHarnessInstall,
          shells,
          onShellInstall,
          harnessesModifier = harnessesModifier,
        )
        CatalogToolsSection(tools, onToolInstall)
      }
    },
    confirmButton = {
      FocusRingTextButton(
        onClick = confirmSave,
        enabled = savable != null,
      ) {
        Text(SAVE_SETTINGS)
      }
    },
    dismissButton = { FocusRingTextButton(onClick = onDismiss) { Text("Cancel") } },
  )
}

/**
 * The cap [capText] asks for: null when blank, which leaves the libraries their default, and a
 * failure when it is neither blank nor a number in [THREAD_CAP_RANGE].
 */
internal fun threadCapOf(capText: String): Result<Int?> {
  val trimmed = capText.trim()
  val cap = trimmed.toIntOrNull()?.takeIf { it in THREAD_CAP_RANGE }
  if (trimmed.isNotEmpty() && cap == null) {
    return Result.failure(IllegalArgumentException("thread cap '$trimmed'; expected $THREAD_CAP_RANGE or blank"))
  }
  return Result.success(cap)
}

/** What one number field of the dialog is called, says under itself, and is tagged as. */
private class SettingsNumberLabel(val label: String, val hint: String, val tag: String)

/** Said under the field whatever was typed, so the range and what `0` means are never a guess. */
private val IDLE_SHUTDOWN_LABEL = SettingsNumberLabel(
  label = "Idle shutdown (minutes)",
  hint = "${IDLE_SHUTDOWN_MINUTES_RANGE.first}-${IDLE_SHUTDOWN_MINUTES_RANGE.last}; 0 = never",
  tag = IDLE_SHUTDOWN_FIELD_TAG,
)

/** Blank rather than idle's `0` for "none": a cap of zero threads means nothing to any library. */
private val THREAD_CAP_LABEL = SettingsNumberLabel(
  label = "Thread cap",
  hint = "${THREAD_CAP_RANGE.first}-${THREAD_CAP_RANGE.last}; blank = library default",
  tag = THREAD_CAP_FIELD_TAG,
)

@Composable
private fun SettingsNumberField(
  text: String,
  isError: Boolean,
  label: SettingsNumberLabel,
  onChange: (String) -> Unit,
) {
  OutlinedTextField(
    value = text,
    onValueChange = onChange,
    isError = isError,
    label = { Text(label.label) },
    supportingText = { Text(label.hint) },
    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    singleLine = true,
    modifier = Modifier.semantics { testTagsAsResourceId = true }.testTag(label.tag),
  )
}

/**
 * Shell, in a code cell's own field - numbered, with its symbol row, and coloured by [ShellSyntax] -
 * framed as a cell is; said under itself when it runs and what a failure does. No typing rules, as
 * the file editor gives a `.sh` file none, and no completions, since no kernel is there to ask.
 */
@Composable
internal fun StartupScriptField(script: TextFieldState) {
  var focused by remember { mutableStateOf(false) }
  Column(Modifier.padding(top = Spacing.sm)) {
    // The field carries the name, so the heading is drawn and cleared out of the tree: two nodes
    // answering to one string sent a flow to the label (`SearchSidePanelTest`).
    Text(STARTUP_SCRIPT_NAME, Modifier.clearAndSetSemantics { }, style = MaterialTheme.typography.labelLarge)
    CodeCellField(
      state = script,
      asks = CellFieldAsks(onSourceEdited = {}),
      reading = CodeFieldReading(
        // A shell script in a code field's own shape, with no kernel behind it to suggest anything.
        settings = EditorSettings(completionEnabled = false),
        fieldName = STARTUP_SCRIPT_NAME,
        highlighter = remember { ShellSyntax() },
        typing = NO_TYPING,
      ),
      modifier = Modifier.fillMaxWidth().cellEditorBox(editing = focused),
      fieldModifier = Modifier
        .onFocusChanged { focused = it.isFocused }
        .semantics { testTagsAsResourceId = true }
        .testTag(STARTUP_SCRIPT_FIELD_TAG),
    )
    Text(
      "sh, before the server on every start; a non-zero exit fails the start",
      style = MaterialTheme.typography.bodySmall,
    )
  }
}
