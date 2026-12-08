package dittocad.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type

/**
 * The keys of a dialog or a popup open over the window, read from the keymap as every key is ([keysFor], the window's
 * [LocalKeys]): the keys that cancel a tool [cancel] it, those that apply one [confirm] it, with [confirmWith] held where
 * typing in it would take them alone, as a description takes Enter. Taken before whatever in it has the keyboard.
 * Every dialog's keys go through this one path, so rebinding Apply or Cancel rebinds them too; KeyHandlersTest keeps
 * any other raw key handler out.
 */
fun Modifier.dialogKeys(
    keysFor: (String) -> String?,
    cancel: () -> Unit,
    confirm: (() -> Unit)? = null,
    confirmWith: String = "",
): Modifier = onPreviewKeyEvent { event ->
    val keys = keysOf(event)?.takeIf { event.type == KeyEventType.KeyDown }
    when {
        keys == null -> false
        keys == (keysFor(MoveCommands.TOOL_CANCEL) ?: CANCEL_KEYS) -> true.also { cancel() }
        confirm != null && keys == confirmWith + (keysFor(MoveCommands.TOOL_APPLY) ?: APPLY_KEYS) -> true.also { confirm() }
        else -> false
    }
}

private val CANCEL_KEYS: String get() = Language.spoken.escape()
private val APPLY_KEYS: String get() = Language.spoken.enter()
