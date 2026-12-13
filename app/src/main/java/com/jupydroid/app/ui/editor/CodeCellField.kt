package com.jupydroid.app.ui.editor

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import com.jupydroid.app.domain.port.LanguageHover
import com.jupydroid.app.syntax.IPythonSyntax
import com.jupydroid.app.theme.editorPalette
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.drop

/**
 * One cell's code editor.
 *
 * A plain Compose text field, so IME composing regions, autocorrect, gesture typing,
 * selection handles and the magnifier are the platform's problem rather than ours. What is
 * added sits on top of it and never inside it: colour and bracket matching through
 * [OutputTransformation], which style what is drawn without touching what is stored, the
 * indent/bracket edits through [InputTransformation], and the [lineNumbers] gutter, which reads
 * the field's layout rather than the field reading it.
 *
 * **[state] is the caller's**, which is Compose's own hoisting rule: the text and the caret have
 * a second reader now - the cell's own actions, which need both to split a cell where the caret
 * is - so the state belongs at the lowest ancestor that holds them. Held here it was unreachable
 * from outside, and a field could neither be asked where its caret was nor told about a source it
 * had not typed.
 *
 * ```
 * val state = rememberTextFieldState(cell.source)
 * CodeCellField(state = state, asks = CellFieldAsks(onSourceEdited = { … }), reading = CodeFieldReading(settings))
 * ```
 *
 * **Twenty-nine parameters became five**: its twenty values travel as the [CodeFieldReading] the
 * caller builds once, and its nine acts as [CellFieldAsks], the pair the markdown and raw fields
 * already take (ADR-0239, ADR-0240). The two modifiers keep a slot of their own, because a
 * `testTag` and a focus observer belong to the field's node rather than to the area it is framed
 * in.
 */
@Composable
internal fun CodeCellField(
  state: TextFieldState,
  /** The acts on this field - see [CellFieldAsks]. */
  asks: CellFieldAsks,
  /**
   * The framed area holding the gutter and the field - what `cellEditorBox` draws.
   *
   * The frame goes here rather than on the field because with wrapping off the gutter is a
   * **sibling** of the field (`GutterOverlay`, outside the horizontal scroll so it does not scroll
   * away with the code). A sibling cannot be inside a border drawn on the field: applied there, the
   * frame's top-left is painted over by the gutter and the names start one inner padding above
   * their lines - measured on `SM-X216B`, 49dp of missing border and 7.3dp of offset.
   */
  modifier: Modifier = Modifier,
  /**
   * What belongs to the field's own node and not to the framed area: a `testTag` a flow types
   * into, the focus observer a box's active colour reads, a scroll.
   *
   * Split from [modifier] for [modifier]'s reason: a tag on the area would leave `inputText` no
   * editable node to type into, and a `FocusRequester` on the area would never take the caret.
   */
  fieldModifier: Modifier = Modifier,
  /** What this field is told besides its text - see [CodeFieldReading]. */
  reading: CodeFieldReading = CodeFieldReading(),
) {
  val settings = reading.settings
  val diagnostics = reading.diagnostics
  val breakpoints = reading.breakpoints
  val takesCaret = reading.takesCaret
  val styles = syntaxStyles()
  val matched = bracketMatchStyle()
  val interactions = remember { MutableInteractionSource() }
  val focused = interactions.collectIsFocusedAsState()
  var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
  val codeFontSizeSp = settings.codeFontSizeSp
  val codeStyle = codeSourceStyle(fontSize = codeFontSizeSp.sp)
  val numberStyle = codeStyle.copy(color = editorPalette.lineNumber)
  val gutter = gutterWidth(state.text, numberStyle, settings.lineNumbersShown)
  // Resolved here rather than in the reading: a holder built at the call site cannot carry a
  // remembered default, and a fresh instance per call would make every reading unequal - which is
  // what stops the field being skipped. Both fallbacks are built whether or not they are used, so
  // the `remember` slots do not move with the caller's answer.
  val notebookHighlighter = remember { IPythonSyntax() }
  val highlighter = reading.highlighter ?: notebookHighlighter
  val notebookTyping = remember(settings.autoClosingBrackets, settings.indentUnit) {
    PythonTypingRules(settings.autoClosingBrackets, settings.indentUnit)
  }
  val typing = reading.typing ?: notebookTyping
  // One reading for both ways this gutter reaches the screen: the folded-into-the-chain modifier
  // below and the sibling overlay that wrapping-off mode draws (see [CodeCellArea]).
  val gutterReading = GutterReading(
    text = state.text,
    layout = layout,
    style = numberStyle,
    width = gutter,
    breakpoints = breakpoints,
    diagnostics = diagnostics,
    stoppedLine = reading.stoppedLine,
  )
  val completions by rememberCellCompletions(
    state,
    focused,
    asks.completionsAt,
    enabled = settings.completionEnabled,
  )
  val signatureHelp by rememberCellSignatureHelp(state, focused, highlighter, asks.signatureHelpAt)
  val searchStyles = searchMatchStyles()
  val searching = rememberUpdatedState(reading.search)
  // The code a popup was already answered for, so accepting or dismissing one does not
  // immediately re-offer against the very text it just produced.
  var settled by remember { mutableStateOf<String?>(null) }
  // The line whose squiggle was tapped, whose findings the detail popup lists.
  // Derived visibility: when a republish leaves the line with no
  // findings, there is nothing left to show and the popup goes on its own.
  var detailLine by remember { mutableStateOf<Int?>(null) }
  // The hover the last "Symbol info" ask returned. Null rather than stale on a miss:
  // an answered-nothing clears whatever an earlier ask showed, so the popup never quotes a
  // symbol the caret has since moved off.
  var hover by remember { mutableStateOf<LanguageHover?>(null) }
  val scroll = remember { ScrollState(0) }
  val landingFocus = remember { FocusRequester() }
  val symbolFlash = definitionLandingFlash(state, reading.caretLanding, landingFocus, asks.onCaretLanded)

  // The chord's caret ask lands on the field's own requester - the field has to exist and be
  // on screen before it can hold a caret, the same fact `inViewportChanged` waits on upstream.
  LaunchedEffect(takesCaret) {
    if (!takesCaret) return@LaunchedEffect
    landingFocus.requestFocus()
    asks.onCaretTaken()
  }

  LaunchedEffect(reading.symbolAsk) {
    if (reading.symbolAsk > 0) hover = asks.hoverAt(state.text.toString(), state.selection.end)
  }

  // VS Code's rule - `contentHoverController` cancels the hover on `onDidChangeModelContent`:
  // text that changed under the answer means the answer no longer describes it. Same
  // `state.text` watch `reportCellEdits` runs, minus the debounce - a stale card hides at once.
  LaunchedEffect(state) {
    snapshotFlow { state.text.toString() }.drop(1).collect { hover = null }
  }

  reportCellEdits(state, asks.onSourceEdited)

  val input = reading.input
  input.attachWhileFocused(state, focused.value)

  // The field's own modifier: the focus requester a definition landing asks for is hoisted out
  // of the wrap/no-wrap split, since both branches want the same one - and `symbolFlash` lands
  // on the same `TextLayoutResult` coordinates `diagnosticSquiggles` draws in. It starts from
  // [fieldModifier] rather than from the caller's `modifier`: that one frames the area, so the
  // field's node begins where the frame's inner padding leaves it, which is where the sibling
  // gutter starts too - one origin for the numbers and the text they number.
  val fieldChain = Modifier.fillMaxWidth().then(fieldModifier).focusRequester(landingFocus).semantics {
    contentDescription = reading.fieldName
  }
  // Hoisted above the field rather than written in its arguments: under the box and the keyboard
  // wrapper, a `when` there put the wrap/no-wrap split and the decorator three levels down.
  val lineTapped = { line: Int -> detailLine = line }
  // The squiggle sits after `lineNumbers`: its own trailing `.padding(start = gutter)` makes this
  // `drawBehind` the innermost one, so its draw scope starts at the code's left edge - the
  // `TextLayoutResult` coordinates `drawSquiggleSpan` resolves, one-to-one.
  val lined = fieldChain.lineNumbers(gutterReading, asks.onGutterTap, asks.onGutterLongPress)
  val squiggled = lined.diagnosticSquiggles(diagnostics, layout)
  val tapped = squiggled.diagnosticTaps(diagnostics, layout, onTap = lineTapped)
  val wrapped = tapped.symbolFlash(symbolFlash, layout)
  val scrolled = fieldChain.horizontalScroll(scroll)
  val padded = scrolled.padding(start = gutter)
  val squiggledUnwrapped = padded.diagnosticSquiggles(diagnostics, layout)
  val tappedUnwrapped = squiggledUnwrapped.diagnosticTaps(diagnostics, layout, onTap = lineTapped)
  val unwrapped = tappedUnwrapped.symbolFlash(symbolFlash, layout)
  val fieldLayout = when (settings.codeWrapEnabled) {
    true -> wrapped
    false -> unwrapped
  }
  // The four popups ride the field's own layout node - see [CellPopups] - and are named here for
  // [fieldLayout]'s reason.
  val textLaidOut: Density.(() -> TextLayoutResult?) -> Unit = { result ->
    layout = result()?.also(asks.onLayoutMeasured)
  }
  val highlight = remember(highlighter, styles, matched, searchStyles) {
    HighlightTransformation(highlighter, styles, focused, matched, searching, searchStyles)
  }
  val settledAt = { value: String? -> settled = value }
  val dismissDetail = { detailLine = null }
  val dismissHover = { hover = null }
  val popups: @Composable () -> Unit = {
    CellPopups(
      state = state,
      reading = CellPopupReading(
        layout = layout,
        gutter = gutter,
        diagnostics = diagnostics,
        detailLine = detailLine,
        completions = completions,
        settled = settled,
        hover = hover,
        signatureHelp = signatureHelp,
      ),
      onSettled = settledAt,
      onDetailDismissed = dismissDetail,
      onHoverDismissed = dismissHover,
    )
  }

  CodeCellArea(
    wrapEnabled = settings.codeWrapEnabled,
    modifier = modifier,
    gutter = {
      GutterOverlay(
        reading = gutterReading,
        onGutterTap = asks.onGutterTap,
        onGutterLongPress = asks.onGutterLongPress,
      )
    },
    field = {
      BasicTextField(
        state = state,
        // The gutter's width comes from the line *count*, so it never depends on the layout this
        // callback publishes - which is what keeps writing state from here out of a measure loop.
        // Wrapping off reaches the gutter through [CodeCellArea] rather than through this chain -
        // its own finding that a gutter scrolled inside the same modifiers as the field it
        // decorates scrolls away with it.
        modifier = fieldLayout,
        onTextLayout = textLaidOut,
        textStyle = codeStyle,
        // Source is not prose, so the keyboard must not correct it. Clearing the flag alone did not
        // stop Gboard splitting `getpass` into `get pass`; [SourceKeyboard] asks for the rest.
        // CodeCellFieldKeyboardTest reads both off the EditorInfo.
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
        interactionSource = interactions,
        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
        inputTransformation = typing,
        // The highlight is read through a `State` rather than closed over, so a search moving does
        // not rebuild the transformation - see [HighlightTransformation].
        outputTransformation = highlight,
        // Written inline rather than named above: a local whose declared type takes a composable
        // lambda (`@Composable (innerField: @Composable () -> Unit) -> Unit`) is miscompiled - the
        // Compose runtime casts the field's lambda to a plain `Function1` and crashes on every
        // notebook open. The no-argument slot above and the named wrapper keep this one level.
        decorator = { innerField -> FieldWithPopups(innerField = innerField, popups = popups) },
      )
    },
  )
}

/**
 * The field's area: the source field inside [SourceKeyboard], with the gutter stacked beside it
 * when wrapping is off.
 *
 * The field arrives as a slot because the caller owns its state and transformations; where the
 * keyboard wrapper and the gutter sit are this composable's decisions.
 */
@Composable
private fun CodeCellArea(
  wrapEnabled: Boolean,
  modifier: Modifier,
  gutter: @Composable () -> Unit,
  field: @Composable () -> Unit,
) {
  Box(modifier) {
    SourceKeyboard(content = field)
    if (!wrapEnabled) gutter()
  }
}

/**
 * The field with its popups drawn over it - the `decorator` `BasicTextField` asks for, named so
 * the call site is one level deep.
 *
 * The popups arrive as a slot rather than as a dozen parameters: they capture the field's state,
 * layout and callbacks, and a pass-through parameter list would only repeat [CellPopups]'s own.
 */
@Composable
private fun FieldWithPopups(innerField: @Composable () -> Unit, popups: @Composable () -> Unit) {
  Box {
    innerField()
    popups()
  }
}

/**
 * `_openReference`'s three moves (`goToCommands.ts`) as the field-side effect they are:
 * `Range.collapseToStart` for the caret, `.focus()` on the requester the caller hoisted,
 * and the `symbolHighlight` mark that holds the target range for 350 ms. Answers the
 * flash's live range so the field can draw it on the same `TextLayoutResult` coordinates
 * `diagnosticSquiggles` uses. Its own composable rather than three more branches in
 * [CodeCellField] - detekt counted them.
 */
@Composable
private fun definitionLandingFlash(
  state: TextFieldState,
  caretLanding: DefinitionTarget?,
  focusRequester: FocusRequester,
  onCaretLanded: () -> Unit,
): TextRange? {
  var symbolFlash by remember { mutableStateOf<TextRange?>(null) }
  LaunchedEffect(caretLanding) {
    val landing = caretLanding ?: return@LaunchedEffect
    state.edit { selection = TextRange(landing.offset.coerceIn(0, length)) }
    focusRequester.requestFocus()
    val text = state.text.toString()
    val start = landing.offset.coerceIn(0, text.length)
    symbolFlash = TextRange(start, landing.endOffset.coerceIn(start, text.length))
    onCaretLanded()
  }
  LaunchedEffect(symbolFlash) {
    if (symbolFlash == null) return@LaunchedEffect
    delay(SYMBOL_FLASH_MILLIS)
    symbolFlash = null
  }
  return symbolFlash
}

/** The name of a field whose caller says nothing more specific: a focusable field is never anonymous. */
internal const val CODE_EDITOR_NAME = "Code editor"

/** How long a definition's `symbolHighlight` mark stays on - `_openReference`, 350 ms. */
private const val SYMBOL_FLASH_MILLIS = 350L

/**
 * The typing rules a field with none of its own applies: a shell script's lines are not Python, so
 * the indent and bracket edits would rewrite them. One value rather than `InputTransformation { }`
 * at the call site, because [CodeFieldReading] has to compare equal across recompositions.
 */
internal val NO_TYPING: InputTransformation = InputTransformation { }
