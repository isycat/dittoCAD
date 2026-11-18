package dittocad.ui

import androidx.compose.runtime.staticCompositionLocalOf

/**
 * The model's history from the keyboard while a field has it: [takes] keys bound to Undo or Redo, and [runs] the command
 * they are bound to. A field never keeps a history of its own text: Ctrl+Z is the model's undo everywhere (owner report
 * 576: a size opened by a click on a handle took Ctrl+Z, and the model never showed it undone).
 */
class HistoryKeys(val takes: (String) -> Boolean, val runs: (String) -> Unit)

/** The model's history keys, as the window binds them; none outside a window. */
val LocalHistoryKeys = staticCompositionLocalOf<HistoryKeys?> { null }
