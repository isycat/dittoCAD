package dittocad.ui

import dittocad.model.document.Document
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.round

/**
 * [end] of the distances a face can be moved to, to the step drags are written to (the last of [Document.DECIMALS]
 * places): the step it is, where it lies within a double's rounding of one, so an exact limit is never shaved (owner
 * report 317: a stop at -7.99 for -8); else the step next to it the [inward] way, +1 or -1, so a drag never writes a
 * size past it. An end that is none, infinite, stays so.
 */
internal fun reachEnd(end: Double, inward: Double): Double {
    if (end.isInfinite()) return end
    val steps = end * STEPS_PER_MILLIMETRE
    val nearest = round(steps)
    val whole = when {
        abs(steps - nearest) < ROUNDING * STEPS_PER_MILLIMETRE -> nearest
        inward > 0.0 -> ceil(steps)
        else -> floor(steps)
    }
    return whole / STEPS_PER_MILLIMETRE
}

private val STEPS_PER_MILLIMETRE = 10.0.pow(Document.DECIMALS)

// Within this, in millimetres, an end the kernel gives is the step it is near: a double's rounding of a size, far
// under the step and far over the kernel's own 1e-12 mm on its surfaces.
private const val ROUNDING = 1e-6
