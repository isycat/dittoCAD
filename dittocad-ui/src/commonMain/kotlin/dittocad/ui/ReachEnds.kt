package dittocad.ui

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.round

/**
 * [end] of the distances a face can be moved to, to the micrometre drags are written to: the micrometre it is, where it
 * lies within a double's rounding of one, so an exact limit is never shaved (owner report 317: a stop at -7.99 for -8);
 * else the micrometre next to it the [inward] way, +1 or -1, so a drag never writes a size past it. An end that is
 * none, infinite, stays so.
 */
internal fun reachEnd(end: Double, inward: Double): Double {
    if (end.isInfinite()) return end
    val micrometres = end * MICROMETRES
    val nearest = round(micrometres)
    val whole = when {
        abs(micrometres - nearest) < ROUNDING * MICROMETRES -> nearest
        inward > 0.0 -> ceil(micrometres)
        else -> floor(micrometres)
    }
    return whole / MICROMETRES
}

private const val MICROMETRES = 1000.0

// Within this, in millimetres, an end the kernel gives is the micrometre it is near: a double's rounding of a size, far
// under the micrometre and far over the kernel's own 1e-12 mm on its surfaces.
private const val ROUNDING = 1e-6
