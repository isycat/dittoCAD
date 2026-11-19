package dittocad.ui

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned

/**
 * The click that gives a field the keyboard selects all it holds (owner report 212): the caret that click puts down,
 * while it is held and as it is let go, gives way to the whole value. A drag from it selects as it drags; a key, another
 * press or a change to the text is the user's own. Only what the user does decides it, never how long it took, so a
 * slow click or a late frame selects the whole value all the same.
 */
internal class FocusClick {
    private var pointer = Pointer.AWAY
    private var from = Offset.Zero
    private var pressing: PointerId? = null
    private var placed: LayoutCoordinates? = null
    private var focusing = false

    private enum class Pointer { AWAY, DOWN, LET_GO }

    /** The field took the keyboard: by the click under way, if one is, whose caret is to give way. */
    fun focused() {
        focusing = pointer != Pointer.AWAY
    }

    /**
     * Whether a change of the selection alone, [selectionOnly], is the focusing click's, to give way to the value: every
     * one until the user presses, drags or types again, however many the field makes as the click is held and let go.
     */
    fun yields(selectionOnly: Boolean): Boolean {
        if (!selectionOnly) focusing = false
        return focusing
    }

    /**
     * What the pointer and the keys do on the field, seen before the field itself sees them. Only the pointer that
     * pressed counts while it is down: another moving meanwhile, as a hovering mouse does, leaves the click alone. How far
     * it went is measured in the window, so a field that grows as it takes the keyboard does not make a still pointer drag.
     */
    fun watching(): Modifier = Modifier.onGloballyPositioned { placed = it }.pointerInput(this) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                when (event.type) {
                    PointerEventType.Press -> event.changes.firstOrNull { it.changedToDown() }?.let {
                        pointer = Pointer.DOWN
                        pressing = it.id
                        from = inWindow(it.position)
                        focusing = false
                    }
                    PointerEventType.Move -> {
                        val held = event.changes.firstOrNull { it.id == pressing && it.pressed }
                        when {
                            pointer != Pointer.DOWN -> pointer = Pointer.AWAY
                            held != null && (inWindow(held.position) - from).getDistance() > viewConfiguration.touchSlop -> focusing = false
                        }
                    }
                    PointerEventType.Release -> if (event.changes.any { it.id == pressing && it.changedToUp() }) pointer = Pointer.LET_GO
                }
            }
        }
    }.onPreviewKeyEvent {
        focusing = false
        false
    }

    private fun inWindow(at: Offset): Offset = placed?.takeIf { it.isAttached }?.localToWindow(at) ?: at
}
