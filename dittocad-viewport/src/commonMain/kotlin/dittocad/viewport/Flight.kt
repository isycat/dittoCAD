package dittocad.viewport

import dittocad.kernel.math.Vec3
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.sign
import kotlin.math.tan

/** What pushing a six-axis controller's cap moves: the model, as a mouse drag does, or the camera, the other way. */
enum class FlightMode { MOVES_MODEL, MOVES_CAMERA }

/**
 * How a six-axis controller moves the view: [mode], how fast it pans and zooms and how fast it turns, as multiples of
 * the usual speed, whether only the axis pushed furthest counts, which axes go the other way ([reversed]) and which
 * move nothing ([off]).
 */
data class Flight(
    val mode: FlightMode = FlightMode.MOVES_MODEL,
    val panZoomSpeed: Double = 1.0,
    val turnSpeed: Double = 1.0,
    val dominantOnly: Boolean = false,
    val reversed: Set<MotionAxis> = emptySet(),
    val off: Set<MotionAxis> = emptySet(),
) {
    companion object {
        /** At full push and the usual speed: radians turned, view heights panned and e-folds of distance zoomed a second. */
        const val TURN_RATE = PI
        const val PAN_RATE = 1.0
        const val ZOOM_RATE = 1.5
    }
}

/**
 * Moved as [motion], held for [seconds], moves the view, turning and zooming about [pivot], which stays where it is on
 * the screen. The camera has no roll, so it turns as a turntable does: twisting the cap turns about the vertical,
 * tilting it towards the user or away tilts the view, and tilting it sideways does nothing. As the model moves: the cap
 * to the right moves it right, up moves it up the model's Z, away zooms out, clockwise seen from above turns it clockwise seen from
 * above, and towards the user tilts its top towards the user.
 */
fun Camera.flown(motion: SixAxis, seconds: Double, pivot: Vec3, flight: Flight = Flight()): Camera {
    val pushed = MotionAxis.entries.fold(SixAxis.STILL) { m, axis -> m.with(axis, flight.taken(axis, motion[axis])) }
        .let { if (flight.dominantOnly) dominant(it) else it }
    // The device reports each axis the other way from how the camera pans and turns (SixAxis); moving the camera, the same way.
    val sense = if (flight.mode == FlightMode.MOVES_MODEL) -1.0 else 1.0
    val turn = sense * Flight.TURN_RATE * flight.turnSpeed * seconds
    val pan = sense * Flight.PAN_RATE * flight.panZoomSpeed * seconds
    val zoom = sense * Flight.ZOOM_RATE * flight.panZoomSpeed * seconds
    val turned = if (pushed.rz == 0.0 && pushed.rx == 0.0) this else orbitedAbout(pivot, pushed.rz * turn, pushed.rx * turn)
    // Panned in view heights at the pivot's depth, as a drag in a view one pixel tall: across the screen, and up and down
    // the model's Z, never the tilted screen's up. The pivot is what it turns and zooms about, so a
    // push moves what is there as fast however the view came where it is.
    val depth = turned.depthOf(pivot).takeIf { it > Camera.NEAR } ?: turned.distance
    val across = if (pushed.tx == 0.0) turned else turned.panned(pushed.tx * pan, 0.0, 1, depth)
    val panned = if (pushed.tz == 0.0) across else across.raised(pushed.tz * pan, 1, depth)
    if (pushed.ty == 0.0) return panned
    val factor = exp(-pushed.ty * zoom)
    return panned.copy(
        target = pivot + (panned.target - pivot) * factor,
        distance = panned.distance * factor,
        gridDistance = panned.gridDistance * factor,
    )
}

// How far [axis] counts, pushed to [value]: nothing where it is off, the other way where it is reversed.
private fun Flight.taken(axis: MotionAxis, value: Double): Double = when (axis) {
    in off -> 0.0
    in reversed -> -beyondDeadZone(value)
    else -> beyondDeadZone(value)
}

// Past the dead zone, scaled so a push grows from zero at its edge to one at full push.
private fun beyondDeadZone(value: Double): Double =
    if (abs(value) < SixAxis.DEAD_ZONE) 0.0 else sign(value) * (abs(value) - SixAxis.DEAD_ZONE) / (1 - SixAxis.DEAD_ZONE)

// The axis pushed furthest alone; sideways tilt moves nothing, so it never wins.
private fun dominant(motion: SixAxis): SixAxis =
    MotionAxis.entries.filter { it != MotionAxis.RY }.maxBy { abs(motion[it]) }.let { SixAxis.STILL.with(it, motion[it]) }

/**
 * Moved along the world's vertical, not the screen's up, as far as a drag of [dy] pixels up a view [height] pixels tall
 * pans it: what is at the target goes up or down the model's Z however the view is tilted.
 */
private fun Camera.raised(dy: Double, height: Int, depth: Double): Camera {
    val perPixel = 2.0 * tan(fieldOfView / 2) * (if (orthographic) distance else depth) / height
    return copy(target = target + turned(turn, Vec3(0.0, 0.0, 1.0)) * (dy * perPixel))
}
