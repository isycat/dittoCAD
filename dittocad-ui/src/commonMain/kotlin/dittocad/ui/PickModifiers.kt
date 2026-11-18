package dittocad.ui

import androidx.compose.ui.input.pointer.PointerKeyboardModifiers
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isMetaPressed
import androidx.compose.ui.input.pointer.isShiftPressed

/**
 * Whether a click with these keys held adds what it picks to the selection, or takes it out again: Shift, Ctrl or
 * (on a Mac) Cmd, the same on the model, in a sketch and in every list (owner, 2026-11-16).
 */
val PointerKeyboardModifiers.addsToSelection: Boolean get() = isShiftPressed || isCtrlPressed || isMetaPressed
