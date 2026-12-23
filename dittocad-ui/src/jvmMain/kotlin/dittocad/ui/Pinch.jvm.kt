package dittocad.ui

import androidx.compose.ui.input.pointer.PointerEvent

// The desktop's windows are handed no pinch of a touchpad apart from the wheel.
internal actual fun PointerEvent.pinched(): Float = 0f
