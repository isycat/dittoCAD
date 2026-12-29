package dittocad.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.OutputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEvent
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.isAltPressed
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Popup
import androidx.compose.ui.window.PopupProperties
import com.isycat.compose.code.Carets
import com.isycat.compose.code.CodeCarets
import com.isycat.compose.code.CodeEditing
import com.isycat.compose.code.CodeHistory
import com.isycat.compose.code.CodeTheme
import com.isycat.compose.code.HighlightKey
import com.isycat.compose.code.KotlinKeys
import com.isycat.compose.code.Literals
import com.isycat.compose.code.TextChange
import com.isycat.compose.code.TextEffect
import com.isycat.compose.code.TokenStyle
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.Floating
import com.isycat.compose.ditto.InlineEdit
import com.isycat.compose.ditto.Keycaps
import com.isycat.compose.ditto.ScrollHints
import com.isycat.compose.ditto.ScrollKind
import com.isycat.compose.ditto.SuggestionList
import com.isycat.compose.ditto.TooltipSurface
import com.isycat.compose.ditto.floating
import com.isycat.compose.ditto.middleScroll
import dittocad.code.Assist
import dittocad.code.CodeToken
import dittocad.code.Declaration
import dittocad.code.Suggestion
import dittocad.code.SuggestionKind
import dittocad.code.Suggestions
import dittocad.code.TokenKind
import dittocad.code.units.Quantity
import dittocad.model.evaluation.SourceEdit
import kotlinx.coroutines.launch
import com.isycat.compose.ditto.Suggestion as Offer

/** Marks the script editor. */
const val SCRIPT_EDITOR = "script-editor"

/** Marks the list of what may be written at the caret. */
const val SCRIPT_SUGGESTIONS = "script-suggestions"

/**
 * A script's code, edited as a code editor edits it: coloured by [theme] from the language's tokens ([Assist.tokens]),
 * its lines numbered beside it, its code from the top of the box; and, as a name or a dot is typed or Ctrl+Space is
 * pressed, what may be written at the caret ([Assist.suggestions]) listed there: Up and Down choose, Enter or Tab writes
 * the one chosen, Escape closes the list. Ctrl+Enter asks to [run] the code. Ctrl+B, or a click with Ctrl held, goes to
 * where the name at the caret is declared ([Assist.declarationAt]): in the code, it is selected there; a model
 * parameter is gone [toParameter]; and a name under the pointer with Ctrl held says its declaration over it. Where the
 * code's [problem] has a fix, Alt+Enter or its bulb offers it in a list of its own. Shift+F6 renames the name at the caret with every use of its declaration
 * ([Assist.renamed]), in a field over it: Enter renames, Escape leaves it. Its keys edit as an IDE's do ([CodeEditing]):
 * brackets and quotes pair, Enter keeps the indent, Tab and Shift+Tab indent and outdent with spaces, Ctrl+/ comments
 * lines, Ctrl+D duplicates, Ctrl+Shift+K deletes lines, Alt+Up and Alt+Down move them, Home goes to the code, Ctrl+C
 * and Ctrl+X with nothing selected take the caret's line, which pastes back in as a line. Several carets, as JetBrains
 * IDEs make them ([CodeCarets]): Alt+J selects the word at the caret, then each next place it stands, Alt+Shift+J takes
 * the last back, Ctrl+Alt+Shift+J selects every place, a click with Alt held adds a caret, Escape leaves the oldest; then
 * typing and the keys above act at every caret, the arrows, Home and End move each, and copying takes every selection,
 * pasting back a piece at each. Ctrl+Z
 * undoes each edit, Ctrl+Y and Ctrl+Shift+Z redo it ([CodeHistory]). Where [theme] is not ready yet, the code shows in
 * the window's colours.
 */
@Composable
fun ScriptEditor(
    value: TextFieldValue,
    onValue: (TextFieldValue) -> Unit,
    assist: Assist,
    parameters: Map<String, Quantity>,
    theme: CodeTheme?,
    run: () -> Unit,
    modifier: Modifier = Modifier,
    toParameter: (String) -> Unit = {},
    problem: CodeProblem? = null,
) {
    val colors = MaterialTheme.colorScheme
    val palette = theme?.palette
    val background = palette?.background ?: colors.surfaceContainerHigh
    val foreground = palette?.foreground ?: colors.onSurface
    val textStyle = codeStyle(theme).copy(color = foreground)
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var offered by remember { mutableStateOf<Suggestions?>(null) }
    var chosen by remember { mutableIntStateOf(0) }
    // Where the code starts across the editor, past its line numbers: where the list of suggestions is placed from.
    var fieldLeft by remember { mutableIntStateOf(0) }
    val scroll = rememberScrollState()
    // The text as it is, changed at once by each key, so the next key acts on what this one left, however fast they come.
    val state = remember { TextFieldState(value.text, value.selection) }
    val history = remember { CodeHistory() }
    val lexed = remember(assist) { Lexed(assist) }
    val keys = parameters.keys
    val keysNow by rememberUpdatedState(keys)
    val onValueNow by rememberUpdatedState(onValue)
    // The values given to the caller, newest last: one handed back is not a change made elsewhere.
    val gave = remember { ArrayDeque<TextFieldValue>() }
    val asked = remember { Asked() }
    val copied = remember { CopiedLine() }
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    // The selections made before the field's own, oldest first: keys and typing act at these and the field's alike.
    var others by remember { mutableStateOf(emptyList<TextRange>()) }
    // Whether Alt+J matches whole words: where it began from a caret, on the word at it.
    var wholeWords by remember { mutableStateOf(false) }

    fun now() = TextFieldValue(state.text.toString(), state.selection)

    fun put(next: TextFieldValue) = state.edit {
        val change = TextChange.between(asCharSequence().toString(), next.text)
        if (change.start != change.end || change.insert.isNotEmpty()) replace(change.start, change.end, change.insert)
        selection = next.selection
    }

    // Every change the editor makes goes through here, so it can be undone.
    fun edit(next: TextFieldValue) {
        history.record(now(), next)
        asked.offer = false
        put(next)
    }

    fun carets() = Carets(state.text.toString(), others + state.selection)

    fun putCarets(next: Carets) {
        others = next.selections.dropLast(1)
        put(next.value)
    }

    // An edit made at every caret, undone as one.
    fun editEach(change: (TextFieldValue) -> TextFieldValue?) {
        val next = CodeCarets.editEach(carets(), change)
        history.record(now(), next.value)
        asked.offer = false
        putCarets(next)
    }

    LaunchedEffect(value) {
        if (value != now() && value !in gave) {
            others = emptyList()
            gave.clear()
            put(value)
        }
    }

    val text = state.text.toString()
    val highlighting = remember(lexed, keys, theme) { Highlighting(lexed, keys, theme) }
    val input = remember(lexed, history) {
        InputTransformation {
            val before = TextFieldValue(originalText.toString(), originalSelection)
            val typed = typedText(before, TextFieldValue(asCharSequence().toString(), selection))
            val literals = literalsOf(lexed.tokens(before.text, keysNow))
            val many = others
            if (many.isNotEmpty() && typed != null) {
                // What was typed goes in at every caret, as it would at one; what several selections copied, a piece at each.
                val carets = Carets(before.text, many + before.selection)
                val pieces = copied.pieces?.takeIf { it.joinToString("\n") == typed }
                val all = pieces?.let { CodeCarets.pasteEach(carets, it) } ?: CodeCarets.editEach(carets) { at ->
                    typed.singleOrNull()?.let { char -> EDITING.type(at, char, literals) }
                        ?: CodeEditing.replaced(at.text, at.selection.min, at.selection.max, typed)
                }
                val change = TextChange.between(asCharSequence().toString(), all.text)
                replace(change.start, change.end, change.insert)
                selection = all.newest
                others = all.selections.dropLast(1)
            } else {
                // A change typing did not make, as an input method's, is made at the field's caret alone.
                if (many.isNotEmpty()) others = emptyList()
                val line = copied.line?.takeIf { typed != null && typed.length > 1 && typed == it }?.let { EDITING.pasteLine(before, it) }
                (line ?: typed?.singleOrNull()?.let { char -> EDITING.type(before, char, literals) })?.let { made ->
                    val change = TextChange.between(asCharSequence().toString(), made.text)
                    replace(change.start, change.end, change.insert)
                    selection = made.selection
                }
            }
            history.record(before, TextFieldValue(asCharSequence().toString(), selection))
            val last = typed?.lastOrNull()
            asked.offer = when {
                typed == null -> null
                last != null && (last.isLetterOrDigit() || last == '_' || last == '.') -> !literals.surrounds(before.selection.min)
                else -> false
            }
        }
    }

    // Whether the problem's fix is offered at it, and the declaration said of the name under the pointer with Ctrl held.
    var fixing by remember { mutableStateOf(false) }
    var hinted by remember { mutableStateOf<Hinted?>(null) }

    fun close() {
        offered = null
        fixing = false
    }

    fun offer(text: String, caret: Int) {
        val found = assist.suggestions(text, caret, parameters)
        offered = found.takeIf { it.items.isNotEmpty() }
        chosen = 0
    }

    fun write(suggestion: Suggestion) {
        val replacing = offered?.replacing ?: return
        val written = now().text.replaceRange(replacing.start, replacing.end, suggestion.insert)
        edit(TextFieldValue(written, TextRange(replacing.start + suggestion.insert.length)))
        close()
    }

    // A press with Ctrl held, so the caret it moves goes on to the declaration; and the name being renamed, if one is.
    var pressedWithCtrl by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<Renaming?>(null) }

    fun goToDeclaration(text: String, caret: Int) {
        when (val found = assist.declarationAt(text, caret, parameters.keys)) {
            is Declaration.InSource -> put(TextFieldValue(text, TextRange(found.span.start, found.span.end)))
            is Declaration.OfModel -> toParameter(found.name)
            null -> Unit
        }
    }

    // Each change goes to the caller, and decides the list of suggestions and what a press with Ctrl held goes to.
    LaunchedEffect(state) {
        var seen = now()
        snapshotFlow { now() }.collect { next ->
            if (next == seen) return@collect
            val typed = next.text != seen.text
            seen = next
            gave.addLast(next)
            while (gave.size > GAVE) gave.removeFirst()
            onValueNow(next)
            val ask = asked.offer
            asked.offer = null
            when {
                pressedWithCtrl && !typed && next.selection.collapsed -> {
                    pressedWithCtrl = false
                    goToDeclaration(next.text, next.selection.start)
                }
                typed && ask == true -> offer(next.text, next.selection.start)
                else -> close()
            }
        }
    }

    fun startRenaming() {
        val caret = now().selection.start
        val found = assist.declarationAt(now().text, caret) as? Declaration.InSource ?: return
        val name = now().text.substring(found.span.start, found.span.end)
        close()
        val places = lexed.tokens(now().text, keysNow).count { token ->
            token.span == found.span ||
                (
                    now().text.substring(token.span.start, token.span.end) == name &&
                        assist.declarationAt(now().text, token.span.start) == found
                    )
        }
        renaming = Renaming(caret, name, places)
    }

    fun rename(to: String) {
        val request = renaming ?: return
        renaming = null
        val renamed = assist.renamed(now().text, request.caret, to.trim()) ?: return
        edit(TextFieldValue(renamed, TextRange(request.caret.coerceAtMost(renamed.length))))
    }

    // Alt+J: the word at the caret, then each next place it stands; with Shift, the last one taken back.
    fun selectNext(back: Boolean) {
        val now = carets()
        if (back) {
            putCarets(CodeCarets.unselectLast(now))
            return
        }
        if (now.newest.collapsed) {
            wholeWords = true
        } else if (now.selections.size == 1) {
            wholeWords = false
        }
        putCarets(CodeCarets.selectNext(now, wholeWords))
    }

    // While the editor has the keyboard, its own keys among those the platform delivers no key event for.
    var focused by remember { mutableStateOf(false) }
    if (focused) {
        DisposableEffect(Unit) {
            val stop = UndeliveredKeys.take { keys ->
                when (keys) {
                    "Alt+J" -> true.also { selectNext(back = false) }
                    "Shift+Alt+J" -> true.also { selectNext(back = true) }
                    else -> false
                }
            }
            onDispose { stop() }
        }
    }

    // A key while there are several carets: it acts at each, or puts all but the oldest away.
    fun manyKeyed(event: KeyEvent, ctrl: Boolean, shift: Boolean): Boolean {
        val alt = event.isAltPressed
        when {
            event.key == Key.Escape -> {
                val oldest = others.first()
                others = emptyList()
                put(TextFieldValue(state.text.toString(), TextRange(oldest.end)))
            }
            // Copying and cutting take every selection, or a caret's line, a line each on the clipboard.
            ctrl && !shift && !alt && (event.key == Key.C || event.key == Key.X) -> {
                val pieces = CodeCarets.copied(carets())
                copied.pieces = pieces
                copied.line = null
                scope.launch { clipboard.putPlainText(pieces.joinToString("\n")) }
                if (event.key == Key.X) {
                    val next = CodeCarets.cut(carets())
                    history.record(now(), next.value)
                    putCarets(next)
                }
            }
            event.key == Key.Backspace && !ctrl && !alt -> editEach { EDITING.backspace(it) ?: deleted(it, forward = false) }
            event.key == Key.Delete && !ctrl && !alt -> editEach { deleted(it, forward = true) }
            event.key in MOVES && !ctrl && !alt -> {
                val text = state.text.toString()
                val shown = layout
                putCarets(Carets(text, (others + state.selection).map { moved(it, event.key, shift, text, shown) }.distinct()))
            }
            editKey(event, now(), ctrl, shift) != null -> editEach { editKey(event, it, ctrl, shift) }
            else -> {
                // Moving by word or page takes the field's caret alone; anything else, typing among it, goes on to the field.
                if (event.key in MOVES || event.key == Key.PageUp || event.key == Key.PageDown) others = emptyList()
                return false
            }
        }
        close()
        return true
    }

    // The problem where it was found: only while the code is as it was run.
    fun problemNow(): CodeProblem? = problem?.takeIf { it.source == state.text.toString() }

    // The problem's fix made, as an edit to undo like any other.
    fun fix(edit: SourceEdit) {
        val fixed = edit.applied(now().text)
        edit(TextFieldValue(fixed, TextRange(edit.span.start + edit.text.length)))
        close()
    }

    fun keyed(event: KeyEvent): Boolean {
        if (event.type != KeyEventType.KeyDown) return false
        val ctrl = event.isCtrlPressed || event.isMetaPressed
        val shift = event.isShiftPressed
        val list = offered
        val remedy = problemNow()?.edit
        return when {
            // Alt+Enter offers what mends the problem, as JetBrains IDEs do, and Enter does it.
            event.isAltPressed && event.key == Key.Enter && remedy != null -> true.also {
                close()
                fixing = true
            }
            fixing && remedy != null && event.key == Key.Enter && !ctrl -> fix(remedy).let { true }
            fixing && event.key == Key.Escape -> true.also { close() }
            ctrl && event.key == Key.Enter -> run().let { true }
            ctrl && event.key == Key.B -> goToDeclaration(now().text, now().selection.start).let { true }
            shift && event.key == Key.F6 -> startRenaming().let { true }
            ctrl && event.key == Key.Spacebar -> offer(now().text, now().selection.start).let { true }
            list != null && event.key == Key.DirectionDown -> true.also { chosen = (chosen + 1) % list.items.size }
            list != null && event.key == Key.DirectionUp -> true.also { chosen = (chosen - 1 + list.items.size) % list.items.size }
            list != null && (event.key == Key.Enter || event.key == Key.Tab) -> true.also { write(list.items[chosen]) }
            list != null && event.key == Key.Escape -> true.also { close() }
            event.isAltPressed && event.key == Key.J -> true.also {
                if (ctrl && shift) putCarets(CodeCarets.selectAll(carets())) else selectNext(back = shift)
            }
            ctrl && !event.isAltPressed && (event.key == Key.Z || event.key == Key.Y) -> true.also {
                (if (event.key == Key.Y || shift) history.redo(now()) else history.undo(now()))?.let { back ->
                    asked.offer = false
                    others = emptyList()
                    put(back)
                }
                close()
            }
            others.isNotEmpty() -> manyKeyed(event, ctrl, shift)
            // With nothing selected, the field copies or cuts the caret's whole line, which pastes back in as a line.
            ctrl && !shift && !event.isAltPressed && (event.key == Key.C || event.key == Key.X) -> false.also {
                val before = now()
                val line = EDITING.wholeLine(before)
                copied.line = line?.let { before.text.substring(it.min, it.max) }
                copied.pieces = null
                if (line != null) {
                    state.edit { selection = line }
                    if (event.key == Key.C) scope.launch { state.edit { selection = before.selection } }
                }
            }
            else -> editKey(event, now(), ctrl, shift)?.let { next ->
                edit(next)
                close()
                true
            } ?: false
        }
    }

    val caretLine = text.substring(0, state.selection.start.coerceIn(0, text.length)).count { it == '\n' } + 1
    val numbers = gutterNumbers(text, layout)
    // The code fills the editor to its foot, so a click below the last line goes to that line, as an IDE's does.
    val shape = MaterialTheme.shapes.small
    val ring = if (focused) Modifier.border(FOCUS_RING, colors.primary, shape) else Modifier.border(1.dp, colors.outlineVariant, shape)
    val topInset = with(LocalDensity.current) { CODE_TOP.roundToPx() }
    BoxWithConstraints(modifier.clip(shape).background(background).then(ring).testTag(SCRIPT_EDITOR)) {
        val tall = maxHeight
        ScrollHints(scroll, Modifier.middleScroll(scroll), ScrollKind.Bar) {
            Row(Modifier.scrollsWhileDragging(scroll).verticalScroll(scroll)) {
                // Line numbers, in the editor's own text, so they stand level with the lines they number; none beside where
                // a long line wraps on.
                Text(
                    buildAnnotatedString {
                        numbers.forEachIndexed { row, number ->
                            val caretNumber = palette?.lineNumberCaret ?: foreground
                            val style = SpanStyle(
                                color = if (number ==
                                    caretLine
                                ) {
                                    caretNumber
                                } else {
                                    palette?.lineNumber ?: colors.onSurfaceVariant
                                },
                            )
                            if (number != null) withStyle(style) { append(number.toString()) }
                            if (row < numbers.lastIndex) append('\n')
                        }
                    },
                    style = textStyle.copy(textAlign = TextAlign.End),
                    modifier = Modifier.background(
                        palette?.gutter ?: background,
                    ).heightIn(
                        min = tall,
                    ).padding(start = CODE_INSET, top = CODE_TOP, end = GUTTER_GAP, bottom = CODE_TOP).widthIn(min = GUTTER_WIDTH),
                )
                val caretColor = palette?.caret ?: colors.primary
                val selectionColor = palette?.selection ?: colors.primary.copy(alpha = SELECTION_ALPHA)
                CompositionLocalProvider(LocalTextSelectionColors provides TextSelectionColors(caretColor, selectionColor)) {
                    Box(Modifier.weight(1f).onPlaced { fieldLeft = it.positionInParent().x.toInt() }) {
                        BasicTextField(
                            state = state,
                            inputTransformation = input,
                            outputTransformation = highlighting,
                            textStyle = textStyle,
                            cursorBrush = SolidColor(palette?.caret ?: colors.primary),
                            onTextLayout = { result -> layout = result() },
                            modifier = Modifier.fillMaxWidth().heightIn(
                                min = tall,
                            ).padding(top = CODE_TOP, end = CODE_INSET, bottom = CODE_TOP)
                                .drawBehind {
                                    // Where the problem is, underlined in the error colour.
                                    val shown = layout ?: return@drawBehind
                                    problemNow()?.let { drawProblemLine(shown, it.span, colors.error) }
                                }
                                .drawBehind {
                                    // The caret's line, as the theme marks it.
                                    val shown = layout ?: return@drawBehind
                                    val line = shown.getLineForOffset(state.selection.start.coerceIn(0, shown.layoutInput.text.length))
                                    val top = shown.getLineTop(line)
                                    val row = Size(size.width, shown.getLineBottom(line) - top)
                                    drawRect(palette?.caretRow ?: Color.Transparent, Offset(0f, top), row)
                                    // The carets besides the field's own, each with its selection.
                                    val length = shown.layoutInput.text.length
                                    others.forEach { other ->
                                        if (!other.collapsed) {
                                            drawPath(shown.getPathForRange(other.min, other.max.coerceAtMost(length)), selectionColor)
                                        }
                                        val at = shown.getCursorRect(other.end.coerceIn(0, length))
                                        drawRect(caretColor, Offset(at.left, at.top), Size(CARET_WIDTH.toPx(), at.height))
                                    }
                                }
                                .onPreviewKeyEvent(::keyed)
                                .pointerPresses(Unit, PointerEventPass.Initial) { step ->
                                    if (step.kind == StepKind.PRESS) {
                                        pressedWithCtrl = step.keyboardModifiers.isCtrlPressed
                                        // A click with Alt held adds a caret where it lands; any other click leaves only that one.
                                        others = if (step.keyboardModifiers.isAltPressed) others + state.selection else emptyList()
                                    }
                                }
                                .pointerSteps(Unit, PointerEventPass.Initial) { step ->
                                    if (step.kind == StepKind.EXIT || !step.keyboardModifiers.isCtrlPressed) {
                                        hinted = null
                                    } else {
                                        hinted = layout?.let { hintAt(assist, state.text.toString(), it, step.position) }
                                    }
                                }
                                .typingField()
                                .onFocusChanged {
                                    focused = it.isFocused
                                    if (!it.isFocused) close()
                                },
                        )
                        val marked = problemNow()
                        val laid = layout
                        if (marked != null && laid != null) {
                            Box(Modifier.padding(top = CODE_TOP)) {
                                ProblemMark(marked, laid) {
                                    close()
                                    fixing = true
                                }
                            }
                        }
                    }
                }
            }
        }
        val request = renaming
        val laidOut = layout

        // Under the text at [offset], where the lists and the name being renamed stand.
        fun under(offset: Int): IntOffset? = laidOut?.let {
            val at = it.getCursorRect(offset.coerceIn(0, it.layoutInput.text.length))
            IntOffset(fieldLeft + at.left.toInt(), at.bottom.toInt() + topInset - scroll.value)
        }
        request?.let { under(it.caret) }?.let { at ->
            Popup(offset = at, onDismissRequest = { renaming = null }, properties = PopupProperties(focusable = true)) {
                RenameField(request, textStyle, ::rename) { renaming = null }
            }
        }
        val list = offered
        list?.let { under(it.replacing.start) }?.let { at ->
            Popup(offset = at, onDismissRequest = ::close, properties = PopupProperties(focusable = false)) {
                val offers = remember(list) { list.items.map(::offerOf) }
                val typed = text.substring(list.replacing.start.coerceAtMost(text.length), list.replacing.end.coerceAtMost(text.length))
                SuggestionList(offers, chosen, { write(list.items[it]) }, Modifier.testTag(SCRIPT_SUGGESTIONS), typed = typed, code = true)
            }
        }
        val remedy = problemNow()?.takeIf { fixing }
        remedy?.edit?.let { mend ->
            under(remedy.span.start)?.let { at ->
                Popup(offset = at, onDismissRequest = ::close, properties = PopupProperties(focusable = false)) {
                    SuggestionList(
                        remember(mend) { listOf(Offer(mend.says, icon = Icons.Outlined.Lightbulb)) },
                        0,
                        { fix(mend) },
                        Modifier.testTag(CODE_FIXES),
                    )
                }
            }
        }
        hinted?.let { hint ->
            under(hint.at)?.let { at ->
                Popup(offset = at, properties = PopupProperties(focusable = false)) {
                    TooltipSurface(Modifier.testTag(CODE_HINT)) {
                        Row(horizontalArrangement = Arrangement.spacedBy(HINT_GAP), verticalAlignment = Alignment.CenterVertically) {
                            Text(hint.says, style = textStyle)
                            Keycaps(listOf("Ctrl", Language.spoken.clickAsAKey()))
                        }
                    }
                }
            }
        }
    }
}

/** What the declaration of the name [at] a place in the code [says], its line as written. */
private data class Hinted(val at: Int, val says: String)

/** What is said of the name under [position] in [source], laid out as [layout]: its declaration's line; null for no name declared there. */
private fun hintAt(assist: Assist, source: String, layout: TextLayoutResult, position: Offset): Hinted? {
    val row = layout.getLineForVerticalPosition(position.y)
    if (position.x > layout.getLineRight(row) || position.y > layout.getLineBottom(row)) return null
    val caret = layout.getOffsetForPosition(position).coerceAtMost(source.length)
    val found = assist.declarationAt(source, caret) as? Declaration.InSource ?: return null
    val line = source.substring(CodeEditing.lineStart(source, found.span.start), CodeEditing.lineEnd(source, found.span.start))
    return Hinted(layout.getWordBoundary(caret).start, line.trim())
}

/** [suggestion] as the shared list shows it: its signature at the right, what it is by a letter on a tile. */
private fun offerOf(suggestion: Suggestion): Offer = Offer(
    suggestion.label,
    suggestion.signature.removePrefix(suggestion.label),
    mark = when (suggestion.kind) {
        SuggestionKind.PARAMETER -> "p"
        SuggestionKind.VALUE -> "v"
        SuggestionKind.FUNCTION -> "f"
        SuggestionKind.CONSTANT -> "c"
        SuggestionKind.UNIT -> "u"
        SuggestionKind.MEMBER -> "m"
    },
)

/**
 * What the editor last copied or cut itself: a [line] taken whole with nothing selected, which pastes in as a line; or
 * the [pieces] of several selections, which paste back a piece at each where there are as many carets.
 */
private class CopiedLine {
    var line: String? = null
    var pieces: List<String>? = null
}

/** What the last change asks of the list of suggestions: true to offer it, false to close it, null where it typed nothing. */
private class Asked {
    var offer: Boolean? = null
}

/** A script's tokens as an [Assist] reads them, kept for the text last read: the field and its colouring ask for the same. */
private class Lexed(private val assist: Assist) {
    private var read: Triple<String, Set<String>, List<CodeToken>>? = null

    fun tokens(text: String, keys: Set<String>): List<CodeToken> {
        read?.let { (was, wasKeys, tokens) -> if (was == text && wasKeys == keys) return tokens }
        return assist.tokens(text, keys).also { read = Triple(text, keys, it) }
    }
}

/** How many of the values last given to the caller are known as this editor's own. */
private const val GAVE = 64

/** How the script editor edits Kotlin: four spaces an indent, `//` comments. */
private val EDITING = CodeEditing()

/** What a key that edits does to [value], as [CodeEditing] has it; null for a key it leaves to the field. */
private fun editKey(event: KeyEvent, value: TextFieldValue, ctrl: Boolean, shift: Boolean): TextFieldValue? {
    val alt = event.isAltPressed
    return when {
        alt && !ctrl && event.key == Key.DirectionUp -> EDITING.moveLines(value, down = false)
        alt && !ctrl && event.key == Key.DirectionDown -> EDITING.moveLines(value, down = true)
        alt -> null
        ctrl -> when (event.key) {
            Key.Slash -> EDITING.toggleComment(value)
            Key.D -> EDITING.duplicate(value)
            Key.K -> if (shift) EDITING.deleteLines(value) else null
            else -> null
        }
        event.key == Key.Enter || event.key == Key.NumPadEnter -> EDITING.newLine(value)
        event.key == Key.Tab -> if (shift) EDITING.outdent(value) ?: value else EDITING.indent(value)
        event.key == Key.Backspace -> EDITING.backspace(value)
        event.key == Key.MoveHome -> EDITING.home(value, extend = shift)
        else -> null
    }
}

/** The text [next] types or pastes over [value]'s selection, the caret after it; null for any other change. */
internal fun typedText(value: TextFieldValue, next: TextFieldValue): String? {
    val start = value.selection.min
    val end = value.selection.max
    val length = next.text.length - (value.text.length - (end - start))
    if (length <= 0 || next.selection != TextRange(start + length)) return null
    val typed = next.text.substring(start, start + length)
    return typed.takeIf { next.text == value.text.replaceRange(start, end, typed) }
}

/** [range] moved by [key] (Left, Right, Home, End, Up or Down) in [text] laid out as [layout]; [shift] selects. */
internal fun moved(range: TextRange, key: Key, shift: Boolean, text: String, layout: TextLayoutResult?): TextRange {
    val caret = range.end
    val collapsing = !shift && !range.collapsed && (key == Key.DirectionLeft || key == Key.DirectionRight)
    return when {
        key == Key.MoveHome -> EDITING.home(TextFieldValue(text, range), extend = shift).selection
        collapsing -> TextRange(if (key == Key.DirectionLeft) range.min else range.max)
        else -> {
            val to = when (key) {
                Key.DirectionLeft -> (caret - 1).coerceAtLeast(0)
                Key.DirectionRight -> (caret + 1).coerceAtMost(text.length)
                Key.MoveEnd -> CodeEditing.lineEnd(text, caret)
                else -> verticalOf(caret, up = key == Key.DirectionUp, text, layout)
            }
            if (shift) TextRange(range.start, to) else TextRange(to)
        }
    }
}

/** Where a caret at [caret] goes a row [up] or down: as near across as that row has, past the text's ends to them. */
private fun verticalOf(caret: Int, up: Boolean, text: String, layout: TextLayoutResult?): Int =
    if (layout == null || layout.layoutInput.text.text != text) lineAcross(caret, up, text) else rowAcross(caret, up, text.length, layout)

/** [verticalOf] by the rows [layout] draws, a long line's wrapped rows among them. */
private fun rowAcross(caret: Int, up: Boolean, length: Int, layout: TextLayoutResult): Int {
    val row = layout.getLineForOffset(caret) + if (up) -1 else 1
    return when {
        row < 0 -> 0
        row >= layout.lineCount -> length
        else -> {
            val across = layout.getHorizontalPosition(caret, usePrimaryDirection = true)
            layout.getOffsetForPosition(Offset(across, (layout.getLineTop(row) + layout.getLineBottom(row)) / 2))
        }
    }
}

/** [verticalOf] by the text's lines and columns, before it has been laid out. */
private fun lineAcross(caret: Int, up: Boolean, text: String): Int {
    val from = CodeEditing.lineStart(text, caret)
    val line = if (up) from - 1 else CodeEditing.lineEnd(text, caret) + 1
    return when {
        line < 0 -> 0
        line > text.length -> text.length
        else -> CodeEditing.lineStart(text, line).let { start -> (start + caret - from).coerceAtMost(CodeEditing.lineEnd(text, start)) }
    }
}

/** [value]'s selection deleted, or with none the character before its caret, or after it [forward]; null at the text's end. */
private fun deleted(value: TextFieldValue, forward: Boolean): TextFieldValue? {
    val selection = value.selection
    if (!selection.collapsed) return CodeEditing.replaced(value.text, selection.min, selection.max, "")
    val caret = selection.start
    return when {
        forward && caret < value.text.length -> CodeEditing.replaced(value.text, caret, caret + 1, "")
        !forward && caret > 0 -> CodeEditing.replaced(value.text, caret - 1, caret, "")
        else -> null
    }
}

/** The keys that move a caret, which with several carets move each. */
private val MOVES = setOf(Key.DirectionLeft, Key.DirectionRight, Key.DirectionUp, Key.DirectionDown, Key.MoveHome, Key.MoveEnd)

/** Where the script's strings and comments are, from its tokens. */
private fun literalsOf(tokens: List<CodeToken>) = Literals(
    strings = tokens.filter { it.kind == TokenKind.STRING }.map { it.span.start until it.span.end },
    comments = tokens.filter { it.kind == TokenKind.COMMENT }.map { it.span.start until it.span.end },
)

/**
 * The number beside each row the editor draws [text] in: a line's number on its first row, none on the rows a long line
 * wraps onto, as [layout] lays them out; one row a line while the text has not been laid out yet.
 */
internal fun gutterNumbers(text: String, layout: TextLayoutResult?): List<Int?> {
    val logical = text.count { it == '\n' } + 1
    if (layout == null || layout.layoutInput.text.text != text) return (1..logical).toList()
    var line = 0
    return (0 until layout.lineCount).map { row ->
        val start = layout.getLineStart(row)
        if (start == 0 || text.getOrNull(start - 1) == '\n') ++line else null
    }
}

/** A name being renamed: where the caret was, the name as it is, and how many [places] of the code read it. */
private data class Renaming(val caret: Int, val name: String, val places: Int)

/** The new name for a rename, taking the keyboard: Enter [renames] to it, Escape [leaves] it as it was. */
@Composable
private fun RenameField(renaming: Renaming, textStyle: TextStyle, renames: (String) -> Unit, leaves: () -> Unit) {
    Row(
        Modifier.floating(Floating.Panel).padding(start = 12.dp, top = 4.dp, end = 8.dp, bottom = 4.dp).testTag(SCRIPT_RENAME),
        Arrangement.spacedBy(HINT_GAP),
        Alignment.CenterVertically,
    ) {
        InlineEdit(renaming.name, renames, {
            leaves()
        }, Modifier.width(RENAME_WIDTH), style = textStyle.copy(color = Ditto.colors.onSurface))
        Text(
            if (renaming.places ==
                1
            ) {
                Language.spoken.onePlace()
            } else {
                Language.spoken.placesRead(renaming.places)
            },
            style = Ditto.type.caption,
            color = Ditto.colors.onSurfaceVariant,
        )
        Keycaps(listOf("Enter"))
    }
}

/** The editor's text: monospaced, at the theme's size where it gives one, a little smaller than the window's otherwise. */
@Composable
private fun codeStyle(theme: CodeTheme?): TextStyle {
    val font = theme?.font
    val size = font?.size?.coerceIn(MIN_FONT, MAX_FONT) ?: DEFAULT_FONT
    val height = when {
        font == null -> size * DEFAULT_SPACING
        font.lineHeightPixels -> font.lineSpacing * size / font.size
        else -> size * font.lineSpacing
    }
    return MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace, fontSize = size.sp, lineHeight = height.sp)
}

/** A script's text coloured by [theme], each token by the kind of text its key names, as the field shows it. */
private class Highlighting(private val lexed: Lexed, private val keys: Set<String>, private val theme: CodeTheme?) : OutputTransformation {
    override fun TextFieldBuffer.transformOutput() {
        val text = asCharSequence().toString()
        coloursOf(text, lexed.tokens(text, keys), theme).forEach { (style, range) -> addStyle(style, range.first, range.last + 1) }
    }
}

/** The colour of each of [tokens] in [text] as [theme] colours it: a token's style and the characters it covers. */
internal fun coloursOf(text: String, tokens: List<CodeToken>, theme: CodeTheme?): List<Pair<SpanStyle, IntRange>> {
    if (theme == null) return emptyList()
    return tokens.mapIndexedNotNull { index, token ->
        if (token.span.end > text.length) return@mapIndexedNotNull null
        val written = text.substring(token.span.start, token.span.end)
        val before = tokens.getOrNull(index - 1)?.span?.let { text.substring(it.start, it.end.coerceAtMost(text.length)) }
        spanOf(theme.style(keyOf(token.kind, written, before)))?.let { it to (token.span.start until token.span.end) }
    }
}

/** A theme's style as Compose draws text: its colour, background, weight, slant and line; null for none of them. */
internal fun spanOf(style: TokenStyle): SpanStyle? {
    if (style == TokenStyle.PLAIN) return null
    val decoration = when (style.effect) {
        TextEffect.UNDERLINE, TextEffect.BOLD_UNDERLINE, TextEffect.WAVE -> TextDecoration.Underline
        TextEffect.STRIKEOUT -> TextDecoration.LineThrough
        else -> null
    }
    return SpanStyle(
        color = style.foreground ?: Color.Unspecified,
        background = style.background ?: Color.Unspecified,
        fontWeight = if (style.bold) FontWeight.Bold else null,
        fontStyle = if (style.italic) FontStyle.Italic else null,
        textDecoration = decoration,
    )
}

/**
 * The kind of text a token of [kind], written [written], after [before], is to a theme: a keyword as Kotlin's grammars
 * tell them apart, a function where it is declared or called, a script's parameter as the top-level property it is, a
 * unit as the property it is on its number, each bracket and separator as itself.
 */
internal fun keyOf(kind: TokenKind, written: String, before: String?): HighlightKey = when (kind) {
    TokenKind.KEYWORD -> when (written) {
        in CONTROL -> KotlinKeys.CONTROL_KEYWORD
        in DECLARING -> KotlinKeys.DECLARING_KEYWORD
        "true", "false", "null" -> KotlinKeys.LITERAL_KEYWORD
        "this", "super" -> KotlinKeys.SELF_KEYWORD
        in MODIFIERS -> KotlinKeys.MODIFIER_KEYWORD
        else -> KotlinKeys.KEYWORD
    }
    TokenKind.NUMBER -> KotlinKeys.NUMBER
    TokenKind.UNIT -> KotlinKeys.EXTENSION_PROPERTY
    TokenKind.STRING -> KotlinKeys.STRING
    TokenKind.COMMENT -> if (written.startsWith("/*")) KotlinKeys.BLOCK_COMMENT else KotlinKeys.LINE_COMMENT
    TokenKind.FUNCTION -> if (before == "fun") KotlinKeys.FUNCTION_DECLARATION else KotlinKeys.FUNCTION_CALL
    TokenKind.PARAMETER -> KotlinKeys.PACKAGE_PROPERTY
    TokenKind.IDENTIFIER -> KotlinKeys.IDENTIFIER
    TokenKind.OPERATOR -> when (written) {
        "(", ")" -> KotlinKeys.PARENTHESIS
        "{", "}" -> KotlinKeys.BRACES
        "[", "]" -> KotlinKeys.BRACKETS
        "," -> KotlinKeys.COMMA
        ";" -> KotlinKeys.SEMICOLON
        "." -> KotlinKeys.DOT
        else -> KotlinKeys.OPERATION_SIGN
    }
}

private val CONTROL = setOf("if", "else", "when", "for", "while", "do", "return", "break", "continue", "try", "catch", "finally", "throw")
private val DECLARING = setOf("val", "var", "fun", "class", "object", "interface", "typealias", "package", "import", "constructor", "init")
private val MODIFIERS = setOf(
    "abstract", "companion", "const", "data", "enum", "infix", "inline", "internal", "lateinit", "open", "operator", "override",
    "private", "protected", "public", "sealed", "suspend", "tailrec", "vararg",
)

private val CODE_INSET = 6.dp
private val GUTTER_WIDTH = 18.dp
private val GUTTER_GAP = 8.dp
private val CODE_TOP = 6.dp
private val FOCUS_RING = 2.dp
private val HINT_GAP = 8.dp
private val RENAME_WIDTH = 120.dp

/** Marks the field a name is renamed in. */
const val SCRIPT_RENAME = "script-rename"

/** Marks the list of what mends the problem in the code, and what is said of a name with Ctrl held. */
const val CODE_FIXES = "code-fixes"
const val CODE_HINT = "code-hint"
private const val SELECTION_ALPHA = 0.3f
private val CARET_WIDTH = 2.dp
private const val DEFAULT_FONT = 13f
private const val DEFAULT_SPACING = 1.4f
private const val MIN_FONT = 10f
private const val MAX_FONT = 16f
