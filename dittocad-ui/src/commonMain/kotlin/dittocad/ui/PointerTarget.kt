package dittocad.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties

/**
 * Marks what the pointer acts on, a button, a row or a link, as never taking the keyboard: a click on it leaves the
 * keyboard where it was, so every key, Space and Ctrl+Space included, still reaches the keymap rather than clicking it
 * again. Put before the click it modifies. Fields and dialogs, which need the keyboard, take it as ever.
 */
fun Modifier.pointerTarget(): Modifier = focusProperties { canFocus = false }
