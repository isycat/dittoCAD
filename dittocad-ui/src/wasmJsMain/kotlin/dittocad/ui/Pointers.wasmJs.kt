package dittocad.ui

import androidx.compose.ui.input.pointer.PointerIcon

// Compose for the web offers no public resize cursor; the hand marks the handle as something to drag, as cardSTUDIO's.
actual val ResizeAcrossPointer: PointerIcon get() = PointerIcon.Hand
