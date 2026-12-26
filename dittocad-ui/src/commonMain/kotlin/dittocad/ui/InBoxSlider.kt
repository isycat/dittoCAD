package dittocad.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.platform.LocalFocusManager
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.round

/** What a drag of a slider does as it [begin]s, at each value it is [drag]ged to, as written, and as it [end]s. */
class SliderDrag(val begin: () -> Unit, val drag: (String) -> Unit, val end: () -> Unit)

/**
 * A value dragged between [from] and [to] inside its own box, as a plant editor's are (owner, 2026-11-30): the box
 * filled as far as the value stands, a drag across it setting the value, stopping at detents [step] apart, spaced by
 * how wide the range is. It stands [at] now; [written] writes a value as its field takes it; [dragging] says what a drag does. A click still types in it.
 */
class InBoxSlider internal constructor(
    val from: Double,
    val to: Double,
    val at: Double,
    val written: (Double) -> String,
    val dragging: SliderDrag,
) {
    init {
        require(to > from) { "a slider runs from its least to its most" }
    }

    /** How far apart its detents are: the range's size in tenths, rounded down to 1, 2 or 5 of a power of ten. */
    val step: Double = detentStep(to - from)

    /** How far along the box [at] stands, 0 at its start and 1 at its end. */
    val fraction: Double get() = ((at - from) / (to - from)).coerceIn(0.0, 1.0)

    /**
     * The value [fraction] of the way across the box: within the range, kept to a tenth of a detent, and held at a
     * detent, or at either end, where it comes near one.
     */
    fun valueAt(fraction: Double): Double {
        val raw = from + fraction.coerceIn(0.0, 1.0) * (to - from)
        // Between detents it moves by the detents of one detent's width: the same rule, a step smaller.
        val fine = detentStep(step)
        val detent = round(raw / step) * step
        val held = listOf(from, to, detent).firstOrNull { abs(raw - it) <= step * HOLD } ?: (round(raw / fine) * fine)
        return held.coerceIn(from, to)
    }

    /**
     * The detents within the range: as their step is no less than a twenty-fifth of it ([detentStep]), never more than
     * 26 of them, so each is drawn.
     */
    val detents: List<Double>
        get() {
            val first = kotlin.math.ceil(from / step).toLong()
            val last = floor(to / step).toLong()
            return (first..last).map { it * step }
        }
}

/** The step between detents for a range [size] wide: about a tenth of it, rounded down to 1, 2 or 5 of a power of ten. */
internal fun detentStep(size: Double): Double {
    val tenth = size / DETENTS
    val power = 10.0.pow(floor(log10(tenth)))
    return NICE.first { it * power <= tenth * (1 + ROUNDING) } * power
}

/** The box filled to [slider]'s value, its detents marked, and a press dragged across it setting the value. */
@Composable
internal fun Modifier.inBoxSlider(slider: InBoxSlider?, typing: Boolean): Modifier {
    val fill = MaterialTheme.colorScheme.primary.copy(alpha = FILL_ALPHA)
    val tick = MaterialTheme.colorScheme.onSurface.copy(alpha = TICK_ALPHA)
    // Read as it is now by the one handler kept for the box, which a value set by the drag never starts again.
    val now by rememberUpdatedState(slider)
    val typed by rememberUpdatedState(typing)
    // The value last written by the drag under way, null while there is none: each frame writes only a new value.
    val last = remember { arrayOfNulls<String>(1) }
    // Whether the box was being typed in as the press under way came, before the press gave it the keyboard.
    val typingAtPress = remember { BooleanArray(1) }
    val pressedAt = remember { arrayOf(Offset.Zero) }
    val focus = LocalFocusManager.current
    if (slider == null) return this
    // Over the field's own filled frame, which would hide it beneath: faint enough that its text reads through.
    return drawWithContent {
        drawContent()
        drawRect(fill, size = Size(size.width * slider.fraction.toFloat(), size.height))
        slider.detents.forEach { detent ->
            val x = size.width * ((detent - slider.from) / (slider.to - slider.from)).toFloat()
            drawLine(tick, Offset(x, size.height * (1 - TICK_HEIGHT)), Offset(x, size.height), strokeWidth = 1f)
        }
    }.pointerSteps(Unit, PointerEventPass.Initial) { step ->
        val sliding = now ?: return@pointerSteps
        val dragging = last[0] != null
        if (step.kind == StepKind.PRESS) {
            typingAtPress[0] = typed
            pressedAt[0] = step.position
        }
        // Typing in it, a drag selects its text as in any field.
        if (typingAtPress[0] && !dragging) return@pointerSteps
        val written = { sliding.written(sliding.valueAt((step.position.x / size.width.coerceAtLeast(1)).toDouble())) }
        when (step.kind) {
            // A drag something around the box took, or one that scrolls what the box is in, never sets its value.
            StepKind.DRAGGED -> if (!step.consumed && step.slides(pressedAt[0])) {
                claim()
                step.consume()
                // The press gave the box the keyboard: let go, so what it held as typed is not taken over the drag.
                focus.clearFocus()
                sliding.dragging.begin()
                last[0] = written().also(sliding.dragging.drag)
            }
            StepKind.MOVE -> if (dragging) written().takeIf { it != last[0] }?.let { last[0] = it.also(sliding.dragging.drag) }
            StepKind.RELEASE -> if (dragging) {
                last[0] = null
                step.consume()
                sliding.dragging.end()
            }
            else -> Unit
        }
    }
}

/**
 * Whether this drag, pressed at [from], is one that slides a value: the first button's, and a finger's only sideways, as
 * a finger going up or down scrolls the panel.
 */
internal fun PointerStep.slides(from: Offset): Boolean {
    if (type != PointerType.Touch) return buttons.isPrimaryPressed
    val gone = position - from
    return abs(gone.x) > abs(gone.y)
}

private const val DETENTS = 10.0

/** The steps a detent is spaced at, of a power of ten, largest first. */
private val NICE = listOf(5.0, 2.0, 1.0)
private const val ROUNDING = 1e-9
private const val HOLD = 0.15
private const val FILL_ALPHA = 0.18f
private const val TICK_ALPHA = 0.35f
private const val TICK_HEIGHT = 0.25f
