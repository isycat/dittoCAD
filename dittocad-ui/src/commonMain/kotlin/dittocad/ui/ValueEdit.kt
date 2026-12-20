package dittocad.ui

import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import kotlinx.coroutines.delay

/**
 * A value being edited in a field: what it holds as typed, from [shown], the [definition] as the field writes it, and
 * whether it is [focused]. What is typed is checked by [check] and given to [onCommit] as it is taken: changed, or with
 * [takesUnchanged] as it was, on Enter.
 */
@Stable
internal class ValueEdit(private val definition: String, private val shown: String, private val takesUnchanged: Boolean) {
    // Its caret at its end: a text box lays a short text out as wide as ten letters and shows the part its caret is in,
    // so a value at its end with the caret at its start stood out of sight.
    var value by mutableStateOf(atEnd(shown))
    var focused by mutableStateOf(false)
    var check: (String) -> FieldCheck = { FieldCheck.Invalid("") }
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
        if (degreeSigned(now.definition) == degreeSigned(before ?: definition)) {
            if (live) restore()
            return
        }
        if (before == null) mark = session?.past
        before = before ?: definition
        live = true
        taken = now.definition
        onCommit(now.definition)
    }

    val result: FieldCheck get() = check(value.text)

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
     * Goes on from [before], the edit of the definition this one replaces, as Enter takes a value and the field keeps the
     * keyboard: still focused, the caret or selection where it was (regression case 330).
     */
    fun goOnFrom(before: ValueEdit) {
        focused = before.focused
        if (!focused) return
        if (before.live) {
            value = before.value
            this.before = before.before
            mark = before.mark
            live = true
            return
        }
        val length = value.text.length
        val (start, end) = before.value.selection.let { it.start.coerceAtMost(length) to it.end.coerceAtMost(length) }
        value = value.copy(selection = TextRange(start, end))
    }
}

/** [text] with the caret after it. */
private fun atEnd(text: String) = TextFieldValue(text, TextRange(text.length))

/** A [ValueEdit] of [definition], shown as [shown], kept until either changes. */
@Composable
internal fun rememberValueEdit(
    definition: String,
    shown: String,
    check: (String) -> FieldCheck,
    onCommit: (String) -> Unit,
    takesUnchanged: Boolean = false,
): ValueEdit {
    val last = remember { arrayOfNulls<ValueEdit>(1) }
    // What it goes on from is read once, as it is made: the edit it replaces changing later composes nothing again.
    return remember(definition, shown) {
        ValueEdit(definition, shown, takesUnchanged).apply { Snapshot.withoutReadObservation { last[0]?.let(::goOnFrom) } }
    }.also {
        last[0] = it
        it.check = check
        it.onCommit = onCommit
    }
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
    // Ctrl+click on a name goes to it once the click has put the caret there.
    var ctrlClicked by remember { mutableStateOf(false) }
    // With Ctrl held, the parameter's name under the pointer, found on the text as laid out.
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    var lit by remember { mutableStateOf<IntRange?>(null) }
    val names = LocalParameterNames.current
    // Where the text begins across the box: it stands at the box's end, as a value does.
    var box by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var text by remember { mutableStateOf<LayoutCoordinates?>(null) }
    // A name lit under Ctrl shows the hand over the text's own caret; otherwise the buttons at the box's end keep theirs.
    val ctrlClicks = Modifier.pointerSteps(Unit, PointerEventPass.Initial) { step ->
        if (step.kind == StepKind.PRESS && step.keyboardModifiers.isCtrlPressed) ctrlClicked = true
        val at = step.position
        lit = layout?.takeIf { step.keyboardModifiers.isCtrlPressed && step.kind != StepKind.EXIT }?.let { laid ->
            val offset = laid.getOffsetForPosition(Offset(at.x - textLeft(box, text), laid.size.height / 2f))
            NAME.findAll(edit.value.text).firstOrNull { it.value in names && offset in it.range.first..it.range.last + 1 }?.range
        }
    }.pointerHoverIcon(if (lit != null) PointerIcon.Hand else PointerIcon.Text, overrideDescendants = lit != null)
    edit.session = LocalValueSession.current
    // What is typed is taken live once typing pauses.
    LaunchedEffect(edit, edit.value.text, edit.focused) {
        if (edit.focused) {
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
    Field(
        edit.value,
        { next ->
            val value = edit.value
            // Just focused, the caret the click put down gives way to the value selected, but for Ctrl+click.
            val placing = click.yields(next.text == value.text) && !ctrlClicked
            edit.value = if (placing) next.copy(selection = valueRange(next.text)) else next
            if (ctrlClicked) {
                ctrlClicked = false
                nameAt(next.text, next.selection.start)?.let(goTo)
            }
        },
        modifier.valueWidth(edit.focused, edit).inBoxSlider(look.slider, edit.focused).onGloballyPositioned {
            box = it
        }.then(keys).then(ctrlClicks).then(click.watching()).onFocusChanged { state ->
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
        look.ofValue(),
        ParameterLinks(names, MaterialTheme.colorScheme.primary, lit),
        onTextLayout = { layout = it },
        onTextPlaced = { text = it },
    )
}

/**
 * A value's box as wide as what it holds needs, from [VALUE_LEAST] to [VALUE_MOST], within what it is given (a field
 * that fills its share keeps it): sized to its value as it stood when it took the keyboard, never resized while it is
 * typed in, pointed at or selected (owner, 2026-11-20 and 2026-11-24). A value set from elsewhere, [value] another
 * edit, as a fix's size found or Enter's taken, is measured again whether or not the box has the keyboard: held at the
 * width of the one before, a longer value was cut off, its unit with it.
 */
@Composable
private fun Modifier.valueWidth(focused: Boolean, value: Any): Modifier {
    var settled by remember(value) { mutableStateOf<Int?>(null) }
    // Read in its layout alone: a box measured anew, as each step of an edit sets its value, is laid out again and never
    // composed again for it, typed in or not.
    return widthIn(min = VALUE_LEAST, max = VALUE_MOST)
        .layout { measurable, constraints ->
            val wanted = settled.takeIf { focused } ?: measurable.maxIntrinsicWidth(constraints.maxHeight)
            val width = wanted.coerceIn(constraints.minWidth, constraints.maxWidth)
            val placeable = measurable.measure(constraints.copy(minWidth = width, maxWidth = width))
            layout(placeable.width, placeable.height) { placeable.place(0, 0) }
        }
        .onSizeChanged { if (!focused || settled == null) settled = it.width }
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
