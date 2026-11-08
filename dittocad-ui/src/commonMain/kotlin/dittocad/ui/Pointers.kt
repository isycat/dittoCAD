package dittocad.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon

/** The pointer over something dragged sideways to resize it, as far as the platform has one. */
expect val ResizeAcrossPointer: PointerIcon

fun Modifier.resizeCursor(): Modifier = pointerHoverIcon(ResizeAcrossPointer)
