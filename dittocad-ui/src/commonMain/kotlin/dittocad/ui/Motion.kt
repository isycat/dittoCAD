package dittocad.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.LocalWindowInfo
import dittocad.kernel.math.Vec3
import dittocad.viewport.Flight
import dittocad.viewport.FlightMode
import dittocad.viewport.MotionAxis
import dittocad.viewport.SixAxis
import dittocad.viewport.flown
import kotlinx.coroutines.flow.collectLatest
import kotlin.concurrent.Volatile

/** How a platform's six-axis controllers come to be used: by themselves, when the user asks, or not at all, and why. */
sealed interface MotionConnecting {
    /** The platform finds and opens a device by itself, as the desktop does. */
    data object Automatic : MotionConnecting

    /** The user must pick a device first, as the browser asks; [ask] offers the choice and connects the one picked. */
    class OnRequest(val ask: (MotionInput) -> Unit) : MotionConnecting

    /** No device can be used here, for [reason]. */
    class Unavailable(val reason: String) : MotionConnecting
}

/**
 * A six-axis controller's motion as the platform reads it, off the window's thread: each report overwrites the latest
 * motion, so how often the device reports never matters, and only a change between still and moving is Compose state.
 */
class MotionInput(val connecting: MotionConnecting) {
    /** The name of the device in use; null while none is. */
    var device: String? by mutableStateOf(null)
        private set

    /** Whether the cap is pushed beyond its dead zone: what the view moves for each frame. */
    var moving: Boolean by mutableStateOf(false)
        private set

    @Volatile
    private var latest = SixAxis.STILL

    /** The motion reported last. */
    fun motion(): SixAxis = latest

    /** Takes [motion] as the cap's now, from any thread. */
    fun report(motion: SixAxis) {
        latest = motion
        val pushed = !motion.still
        if (pushed != moving) moving = pushed
    }

    /** Uses the device named [name], or none where it is null, as one is opened or goes. */
    fun connected(name: String?) {
        device = name
        if (name == null) report(SixAxis.STILL)
    }
}

/** A six-axis controller and how the user chose it to move the view, for the viewport. */
class Motion(val input: MotionInput, val flight: Flight)

val LocalMotion = staticCompositionLocalOf<Motion?> { null }

/**
 * Moves [session]'s view by [motion] each frame while its cap is pushed and the window has the focus, as far as the
 * time since the last frame, about the point [pivot] finds as the push starts. A cap left alone asks for no frames.
 */
@Composable
internal fun FlyEachFrame(session: Session, motion: Motion, pivot: () -> Vec3) {
    val focused = LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(session, motion, focused) {
        if (!focused) return@LaunchedEffect
        snapshotFlow { motion.input.moving }.collectLatest { moving ->
            if (!moving) return@collectLatest
            val about = pivot()
            var last = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                val seconds = ((now - last) / NANOS_PER_SECOND).coerceAtMost(LONGEST_STEP)
                session.view.camera = session.view.camera.flown(motion.input.motion(), seconds, about, motion.flight)
                last = now
            }
        }
    }
}

/** How the user chose six-axis controllers to move the view, kept in [preferences]: as the model moves, at the usual speeds, at first. */
class MotionSettings(private val preferences: Preferences) {
    var flight: Flight by mutableStateOf(
        Flight(
            mode = preferences[MODE]?.let { kept -> FlightMode.entries.firstOrNull { it.name == kept } } ?: FlightMode.MOVES_MODEL,
            panZoomSpeed = speedOf(PAN_ZOOM_SPEED),
            turnSpeed = speedOf(TURN_SPEED),
            dominantOnly = preferences[DOMINANT] == ON,
            reversed = preferences[REVERSED]?.let(::axesOf) ?: reversedBefore(),
            off = preferences[OFF]?.let(::axesOf).orEmpty(),
        ),
    )
        private set

    /** Changes how the view moves by [change], from how it moves now, and keeps it. */
    fun change(change: (Flight) -> Flight) {
        val chosen = change(flight)
        flight = chosen
        preferences[MODE] = chosen.mode.name
        preferences[PAN_ZOOM_SPEED] = chosen.panZoomSpeed.toString()
        preferences[TURN_SPEED] = chosen.turnSpeed.toString()
        preferences[DOMINANT] = onOff(chosen.dominantOnly)
        preferences[REVERSED] = chosen.reversed.joinToString(",") { it.name }
        preferences[OFF] = chosen.off.joinToString(",") { it.name }
    }

    private fun axesOf(kept: String): Set<MotionAxis> =
        kept.split(",").mapNotNullTo(HashSet()) { name -> MotionAxis.entries.firstOrNull { it.name == name } }

    // Kept before each axis turned round alone: pan as left, right, up and down, zoom, and turn as tilt and twist.
    private fun reversedBefore(): Set<MotionAxis> = buildSet {
        if (preferences[REVERSE_PAN] == ON) addAll(listOf(MotionAxis.TX, MotionAxis.TZ))
        if (preferences[REVERSE_ZOOM] == ON) add(MotionAxis.TY)
        if (preferences[REVERSE_TURN] == ON) addAll(listOf(MotionAxis.RX, MotionAxis.RZ))
    }

    private fun speedOf(key: String): Double = preferences[key]?.toDoubleOrNull()?.takeIf { kept -> SPEEDS.any { it.first == kept } } ?: 1.0

    private fun onOff(on: Boolean) = if (on) ON else "off"

    private companion object {
        const val MODE = "motion.mode"
        const val PAN_ZOOM_SPEED = "motion.panZoomSpeed"
        const val TURN_SPEED = "motion.turnSpeed"
        const val DOMINANT = "motion.dominant"
        const val REVERSE_PAN = "motion.reversePan"
        const val REVERSE_ZOOM = "motion.reverseZoom"
        const val REVERSE_TURN = "motion.reverseTurn"
        const val REVERSED = "motion.reversed"
        const val OFF = "motion.off"
        const val ON = "on"
    }
}

/** The speeds offered, as multiples of the usual one, with how each is written. */
internal val SPEEDS = listOf(0.25 to "¼×", 0.5 to "½×", 1.0 to "1×", 2.0 to "2×", 4.0 to "4×")

private const val NANOS_PER_SECOND = 1e9

// A frame that comes late, as after the window was busy, moves the view no further than this many seconds' worth.
private const val LONGEST_STEP = 0.1
