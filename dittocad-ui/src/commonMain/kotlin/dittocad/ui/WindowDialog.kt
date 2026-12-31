package dittocad.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.type
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.isycat.compose.ditto.Button
import com.isycat.compose.ditto.ButtonKind
import com.isycat.compose.ditto.DialogFrame
import com.isycat.compose.ditto.DialogWidth
import com.isycat.compose.ditto.Ditto
import com.isycat.compose.ditto.DittoSized
import com.isycat.compose.ditto.DittoSizes
import com.isycat.compose.ditto.Field
import com.isycat.compose.ditto.PropertyRow
import com.isycat.compose.ditto.ScrollColumn
import toolkit.ui.OverWindow

/**
 * One of the shared dialogs over the whole window, dimmed behind it: every key and the mouse's back and forward buttons are
 * its own while it is open, and nothing behind it acts. [cancel] answers Escape pressed outside it, and [keys] takes the
 * commands that work in it, before what in it has the keyboard: the dialog stands in a layer whose keys the window
 * never hears.
 */
@Composable
fun WindowDialog(cancel: () -> Unit, keys: ((String) -> Boolean)? = null, dialog: @Composable () -> Unit) {
    ModalSurface(cancel, keys)
    val popups = LocalPopups.current
    DisposableEffect(popups) { onDispose { popups.keysInDialog = false } }
    OverWindow({ event -> event.type == KeyEventType.KeyDown && keysOf(event)?.let(popups::keys) == true }) {
        Box(Modifier.onFocusChanged { popups.keysInDialog = it.hasFocus }, propagateMinConstraints = true) { dialog() }
    }
}

/**
 * A question over the window that waits for its answer: Enter and the [main] button run [onMain], Escape, the cross and
 * Cancel run [close]. What it asks for stands in [content]; the ways out besides those two are [others], beside Cancel, or
 * [aside], at the left. A main button that loses something is a [ButtonKind.Danger].
 */
@Composable
internal fun AnswerDialog(
    title: String,
    close: () -> Unit,
    main: String,
    onMain: () -> Unit,
    modifier: Modifier = Modifier,
    width: Dp = DialogWidth.Question,
    kind: ButtonKind = ButtonKind.Main,
    enabled: Boolean = true,
    cancels: Boolean = true,
    aside: @Composable RowScope.() -> Unit = {},
    others: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) = WindowDialog(close) {
    DialogFrame(
        title,
        close,
        modifier.width(width),
        closes = true,
        onEnter = { if (enabled) onMain() },
        foot = {
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(FOOT_GAP), Alignment.CenterVertically) {
                Row(Modifier.weight(1f), Arrangement.spacedBy(FOOT_GAP), content = aside)
                if (cancels) Button(Language.spoken.cancel(), close)
                others()
                Button(main, onMain, kind = kind, enabled = enabled)
            }
        },
    ) {
        ScrollColumn(Modifier.weight(1f, fill = false)) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 4.dp), Arrangement.spacedBy(4.dp), content = content)
        }
    }
}

/** What an [AnswerDialog] says: its [question], where the title doesn't ask it, over what comes of it. */
@Composable
internal fun Asked(about: String, question: String = "") {
    if (question.isNotEmpty()) Text(question, style = Ditto.type.body)
    Text(about, style = Ditto.type.body, color = Ditto.colors.onSurfaceVariant)
}

/** The one text an [AnswerDialog] asks for, which takes the keyboard as it opens; [wrong] says under it why it won't do. */
@Composable
internal fun AskedName(name: String, value: String, onValue: (String) -> Unit, placeholder: String, wrong: String?) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    PropertyRow(name, wraps = wrong != null) {
        // A field in a dialog is as high as its buttons, not as one in a panel, which is what the row makes of it.
        DittoSized(DittoSizes.Standard) {
            Field(
                value,
                onValue,
                name,
                Modifier.weight(1f).focusRequester(focus).typingField { it.hasFocus },
                placeholder = placeholder,
                error = wrong,
                room = wrong != null,
                live = true,
            )
        }
    }
}

private val FOOT_GAP = 8.dp
