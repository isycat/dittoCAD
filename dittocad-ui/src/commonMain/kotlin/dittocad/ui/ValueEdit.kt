package dittocad.ui

import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/**
 * A value being edited in a field: what it holds as typed, from [shown], the [definition] as the field writes it, and
 * whether it is [focused]. What is typed is checked by [check] and given to [onCommit] as it is taken: changed, or with
 * [takesUnchanged] as it was, on Enter.
 */
@Stable
internal class ValueEdit(definition: String, shown: String, private var takesUnchanged: Boolean) {
    private var definition by mutableStateOf(definition)
    private var shown by mutableStateOf(shown)

    /**
     * What its box holds, kept as its definition changes, so a value set anew draws its text again and composes nothing.
     * Its caret at its end: a text box lays a short text out as wide as ten letters and shows the part its caret is in.
     */
    val typed = TextFieldState(shown, TextRange(shown.length))

    /** What its box holds and where its caret or selection is. */
    var value: TextFieldValue
        get() = TextFieldValue(typed.text.toString(), typed.selection)
        set(next) = typed.edit {
            if (!asCharSequence().contentEquals(next.text)) replace(0, length, next.text)
            selection = next.selection
        }
    var focused by mutableStateOf(false)
    var check: (String) -> FieldCheck by mutableStateOf({ FieldCheck.Invalid("") }, referentialEqualityPolicy())

    /** What is selected in it while it has the keyboard; null where nothing is. */
    fun selectedText(): String? = typed.selection.takeIf { focused && !it.collapsed }?.let { typed.text.substring(it.min, it.max).trim() }

    /** The definition it edits, as one thing: another once that changes ([goOn]). */
    var turn by mutableStateOf(Any(), referentialEqualityPolicy())
        private set
    var onCommit: (String) -> Unit = {}

    // What Enter does once what is typed checks and is taken: a box open on the model closes. Nothing else ends an edit:
    // what is taken live as typing pauses leaves the box open and focused.
    var onEntered: () -> Unit = {}

    // What else one Escape in it does, once the value is put back: the tool it opened with taken back.
    var escaped: () -> Unit = {}

    // What was last taken from it, until its definition changes.
    private var taken by mutableStateOf<String?>(null)

    // The definition as it stood before what is typed was shown live, which Escape puts back; null while nothing is.
    private var before: String? = null

    // Whether what is typed was taken live: the edit of the definition it made keeps the text as it is typed.
    private var live = false

    // The session whose document what is typed live changes, and where its document and history stood as the first
    // value was taken live: Escape puts both back, so nothing of the edit is left to undo (report 489).
    var session: Session? = null
    private var mark: List<Session.Step>? = null

    /**
     * Takes what is typed live, once typing pauses, where it checks and differs (report 489); the box stays open and
     * focused, only Enter closing it. A measured size, [takesUnchanged], is taken on Enter alone.
     */
    fun preview() {
        // A measured size is not a dimension yet: taking it makes one, or a new move, which the box then no longer is.
        if (takesUnchanged) return
        val now = taking()?.takeIf { focused } ?: return
        if (now.definition == taken) return
        // Typed back to what it was before anything was taken live: what was taken is put back whole, as Escape does,
        // the model as it stood; a box whose definition stays as it opened, as a handle's, came back from nothing else.
        // Read as shown, so "90°" typed back over "90 deg" is the same value back, nothing taken.
        if (definitionShown(now.definition) == definitionShown(before ?: definition)) {
            if (live) restore()
            return
        }
        if (before == null) mark = session?.past
        before = before ?: definition
        live = true
        taken = now.definition
        onCommit(now.definition)
    }

    /** What its field asks of it now: what [check]s, takes and may be taken as it was. */
    fun take(takesUnchanged: Boolean, check: (String) -> FieldCheck, onCommit: (String) -> Unit) {
        this.takesUnchanged = takesUnchanged
        this.check = check
        this.onCommit = onCommit
    }

    val result: FieldCheck get() = check(typed.text.toString())

    /** What [check] says of what its box holds as it goes on to edit [definition], shown as [shown] ([goOn]). */
    fun resultOf(definition: String, shown: String, check: (String) -> FieldCheck): FieldCheck {
        val goesOn = !isOf(definition, shown) && !(focused && live)
        return check(if (goesOn) shown else typed.text.toString())
    }

    private fun isOf(definition: String, shown: String) = definition == this.definition && shown == this.shown

    /**
     * What is typed as it would be taken, where it checks: the [definition] itself while the box holds what it was shown
     * as, so a value shown otherwise than kept ("90°" for "90 deg") is never taken anew for being left untouched.
     */
    private fun taking(): FieldCheck.Valid? =
        if (value.text == shown) FieldCheck.Valid(null, definition) else check(value.text) as? FieldCheck.Valid

    /**
     * Takes what is typed where it checks, checked again now: Escape may have put the definition back since the last
     * composition. Only Enter, [entered], takes the definition unchanged; leaving the field never does.
     */
    fun commit(entered: Boolean) {
        val now = taking() ?: return
        // Taken for good: shown as the definition writes it, and Escape no longer puts anything back.
        if (live && now.definition == definition) value = value.copy(text = shown, selection = TextRange(shown.length))
        live = false
        before = null
        mark = null
        // Taken once: leaving the field after Enter, before the new definition comes back, takes nothing again.
        val changed = now.definition != definition && now.definition != taken
        val again = entered && takesUnchanged && taken == null
        if (changed || again) {
            taken = now.definition
            onCommit(now.definition)
        }
        if (entered) onEntered()
    }

    /** Puts back the definition as it stood before what is typed was shown live, where it was; whether it was. */
    fun takeBackShown(): Boolean = live.also { if (it) putBack() }

    /** Puts back the definition as it stood before typing began, taken live or not. */
    fun putBack() {
        restore()
        value = atEnd(shown)
    }

    /** The model as it stood before anything typed was taken live, what is typed left as it is. */
    private fun restore() {
        val (was, at) = before to mark
        val kept = taken
        live = false
        before = null
        mark = null
        taken = null
        // Where the definition never changed, as a handle's box's, what was taken is still to be undone.
        val back = was?.takeIf { it != definition || (kept != null && kept != it) }
        back?.let { if (at == null || session?.takeBackTo(at) != true) onCommit(it) }
    }

    /**
     * Goes on to edit [definition], shown as [shown], as Enter takes a value and the field keeps the keyboard: still
     * focused, the caret or selection where it was (regression case 330), the whole value selected where it was selected
     * whole, and what is typed live left as it is typed.
     */
    fun goOn(definition: String, shown: String) {
        if (isOf(definition, shown)) return
        this.definition = definition
        this.shown = shown
        turn = Any()
        taken = null
        if (focused && live) return
        before = null
        mark = null
        live = false
        val last = value
        val whole = !last.selection.collapsed && last.selection == valueRange(last.text)
        val selection = if (whole) valueRange(shown) else last.selection.within(shown.length)
        value = atEnd(shown).let { if (focused) it.copy(selection = selection) else it }
    }

    private fun TextRange.within(length: Int) = TextRange(start.coerceAtMost(length), end.coerceAtMost(length))
}

/** [text] with the caret after it. */
private fun atEnd(text: String) = TextFieldValue(text, TextRange(text.length))

/** The [ValueEdit] of [definition], shown as [shown]: one for as long as its field is there, going on as either changes. */
@Composable
internal fun rememberValueEdit(
    definition: String,
    shown: String,
    check: (String) -> FieldCheck,
    onCommit: (String) -> Unit,
    takesUnchanged: Boolean = false,
): ValueEdit {
    val edit = remember { ValueEdit(definition, shown, takesUnchanged).also { it.check = check } }
    SideEffect {
        edit.take(takesUnchanged, check, onCommit)
        edit.goOn(definition, shown)
    }
    return edit
}

/** [ValueBox] of nothing but its value, outlined while what is typed does not check. */
@Composable
internal fun ValueBox(edit: ValueEdit, modifier: Modifier) {
    val invalid by remember(edit) { derivedStateOf { edit.result is FieldCheck.Invalid } }
    ValueBox(edit, modifier, remember(invalid) { FieldLook(invalid = invalid) })
}

/**
 * The box a value is typed in, for [edit]: focused, it selects the value; Enter takes it, Escape puts it back, leaving
 * takes what checks; each name of a parameter in it is a link, and with Ctrl held the one under the pointer lights up,
 * the pointer a hand, and a click goes to it, as Ctrl+Enter does from the caret.
 */
@Composable
internal fun ValueBox(edit: ValueEdit, modifier: Modifier, look: FieldLook) {
    // The click that gave the field the keyboard, whose caret gives way to the value selected.
    val click = remember { FocusClick() }
    val home = LocalHome.current
    val goTo = LocalGoToParameter.current
    val names = LocalParameterNames.current
    val laid = remember { LaidText() }
    // With Ctrl held, the parameter's name under the pointer.
    var lit by remember { mutableStateOf<IntRange?>(null) }
    // A Ctrl+click's press, and the name it was on, gone to as it is let go.
    val pressed = remember { CtrlPress() }
    // A name lit under Ctrl shows the hand over the text's own caret; otherwise the buttons at the box's end keep theirs.
    val ctrlClicks = Modifier.pointerSteps(Unit, PointerEventPass.Initial) { step ->
        val ctrl = step.keyboardModifiers.isCtrlPressed
        val name = if (ctrl && step.kind != StepKind.EXIT) laid.nameUnder(step.position, edit.typed.text, names) else null
        lit = name?.range
        if (step.kind == StepKind.PRESS) pressed.at(ctrl, name?.value)
        if (step.kind == StepKind.RELEASE) pressed.letGo()?.let(goTo)
    }.pointerHoverIcon(if (lit != null) PointerIcon.Hand else PointerIcon.Text, overrideDescendants = lit != null)
    edit.session = LocalValueSession.current
    // What is typed is taken live once typing pauses.
    LaunchedEffect(edit) {
        snapshotFlow { Triple(edit.typed.text.toString(), edit.focused, edit.turn) }.collectLatest { (_, focused, _) ->
            if (!focused) return@collectLatest
            delay(LIVE_MILLIS)
            edit.preview()
        }
    }
    val keys = Modifier.valueKeys(
        home,
        take = { ctrl ->
            if (!(ctrl && nameAt(edit.value.text, edit.value.selection.start)?.let(goTo) == true)) edit.commit(entered = true)
        },
        putBack = edit::putBack,
        takenBack = edit::takeBackShown,
        escaped = { edit.escaped() },
        refused = { edit.result !is FieldCheck.Valid },
    )
    ValueField(
        edit.typed,
        modifier.valueWidth(edit).inBoxSlider(look.slider, edit.focused).onGloballyPositioned { laid.box = it }
            .then(keys).then(ctrlClicks).then(click.watching()).onFocusChanged { state ->
                if (edit.focused && !state.isFocused) {
                    if (edit.result is FieldCheck.Valid) edit.commit(entered = false) else edit.putBack()
                    // Let go, it keeps no selection.
                    edit.value = edit.value.copy(selection = TextRange(edit.value.text.length))
                }
                if (!edit.focused && state.isFocused) {
                    edit.value = edit.value.copy(selection = valueRange(edit.value.text))
                    click.focused()
                }
                edit.focused = state.isFocused
            },
        remember(look) { look.ofValue() },
        ParameterLinks(names, MaterialTheme.colorScheme.primary, lit),
        // Just focused, the caret the click put down gives way to the value selected, but for Ctrl+click.
        remember(click, pressed) {
            InputTransformation {
                val text = asCharSequence()
                if (click.yields(text.contentEquals(originalText)) && !pressed.ctrl) selection = valueRange(text.toString())
                // A unit typed takes the place of the one shown, which selecting the value left after it.
                if (length > originalText.length || !originalSelection.collapsed) {
                    unitTypedOver(text.toString(), selection.end)?.takeIf { selection.collapsed }?.let { replace(it.min, it.max, "") }
                }
            }
        },
        onTextLayout = { laid.text = it },
        onTextPlaced = { laid.at = it },
    )
}

/** A press on a value with Ctrl held or not, and the parameter's name it was on. */
private class CtrlPress {
    var ctrl = false
        private set
    private var name: String? = null

    fun at(ctrl: Boolean, name: String?) {
        this.ctrl = ctrl
        this.name = name
    }

    /** The name to go to as the press is let go; null where it was on none. */
    fun letGo(): String? = name.also { name = null }
}

/** A value's text as laid out: [text] gives it, [at] where it stands, in the box it stands at the end of, [box]. */
private class LaidText {
    var text: () -> TextLayoutResult? = { null }
    var box: LayoutCoordinates? = null
    var at: LayoutCoordinates? = null

    /** The one of [names] in the text [typed] under [pointer], a place in the box; null where it is on none. */
    fun nameUnder(pointer: Offset, typed: CharSequence, names: Set<String>): MatchResult? = text()?.let { laid ->
        val offset = laid.getOffsetForPosition(Offset(pointer.x - textLeft(box, at), laid.size.height / 2f))
        NAME.findAll(typed).firstOrNull { it.value in names && offset in it.range.first..it.range.last + 1 }
    }
}

/**
 * A value's box as wide as what it holds needs, from [VALUE_LEAST] to [VALUE_MOST], within what it is given (a field
 * that fills its share keeps it): sized to its value as it stood when it took the keyboard, never resized while it is
 * typed in, pointed at or selected (owner, 2026-11-20 and 2026-11-24). A value set from elsewhere, [edit] at another
 * turn, as a fix's size found or Enter's taken, is measured again whether or not the box has the keyboard: held at the
 * width of the one before, a longer value was cut off, its unit with it.
 */
@Composable
private fun Modifier.valueWidth(edit: ValueEdit): Modifier {
    val settled = remember(edit) { SettledWidth() }
    // Read in its layout alone: a box measured anew, as each step of an edit sets its value, is laid out again and never
    // composed again for it, typed in or not.
    return widthIn(min = VALUE_LEAST, max = VALUE_MOST).layout { measurable, constraints ->
        val wanted =
            settled.width.takeIf { edit.focused && settled.turn === edit.turn } ?: measurable.maxIntrinsicWidth(constraints.maxHeight)
        val width = wanted.coerceIn(constraints.minWidth, constraints.maxWidth)
        settled.turn = edit.turn
        settled.width = width
        val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
        layout(placeable.width, placeable.height) { placeable.place(0, 0) }
    }
}

/** How wide a value's box was last laid out, and for which [turn] of its edit. */
private class SettledWidth {
    var turn: Any? = null
    var width: Int = 0
}

// How far into the box [box] its text [text] begins.
private fun textLeft(box: LayoutCoordinates?, text: LayoutCoordinates?): Float =
    if (box?.isAttached == true && text?.isAttached == true) box.localPositionOf(text, Offset.Zero).x else 0f

/**
 * Puts the document and its undo history back as they stood when the history was [at], as Escape takes back a value
 * typed live, leaving no step of it to undo (report 489); whether it could: not in a tool or a drag, whose edits are not
 * steps, nor once a step from before has gone from the history.
 */
private fun Session.takeBackTo(at: List<Session.Step>): Boolean {
    val steps = past.size - at.size
    // A tool's or a drag's edits are its own until it ends, no step of the history.
    if (inTool || gesturing) return false
    if (steps <= 0 || at.indices.any { past[it] !== at[it] }) return false
    undo(steps, forget = true, asTool = true)
    return true
}

/** The session whose document the value boxes within change: Escape takes a value typed live back out of its history. */
val LocalValueSession = staticCompositionLocalOf<Session?> { null }

/** How long typing pauses before what is typed is taken live. */
private const val LIVE_MILLIS = 400L
