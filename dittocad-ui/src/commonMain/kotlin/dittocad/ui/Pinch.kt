package dittocad.ui

import androidx.compose.ui.input.pointer.PointerEvent
import kotlin.math.ln

/**
 * How far two fingers pinching a touchpad zoom out by this scroll event: the natural logarithm of how many times further
 * away it takes the view, negative as the fingers part; zero for a turn of the wheel or two fingers scrolling. Logarithms
 * add up, so the pinches of a frame are one zoom however many events they came in.
 */
internal expect fun PointerEvent.pinched(): Float

/**
 * A browser's wheel events for a touchpad's pinch, which come with Ctrl set though no Ctrl key is held: they count a
 * pinch's logarithm in hundredths. Ctrl held and the wheel turned is no pinch, but the wheel's own notches.
 */
internal object PinchEvents {
    private const val PER_UNIT = 100.0

    /** What the event of [deltaY], with Ctrl set ([ctrl]) and the key down ([ctrlHeld]) or not, zooms out by. */
    fun pinched(deltaY: Double, ctrl: Boolean, ctrlHeld: Boolean): Float = if (ctrl && !ctrlHeld) (deltaY / PER_UNIT).toFloat() else 0f

    /** The wheel event's delta for fingers whose distance grew [grown] times. */
    fun deltaOf(grown: Double): Double = -PER_UNIT * ln(grown)
}
