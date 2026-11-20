package dittocad.ui

/**
 * [length], a length [handle] is dragged to, moved to where the number it sets first changes by whole [step]s: that
 * number lands on a step, a fillet's radius as much as a block's height, however fast it changes as the handle moves.
 * A number that is no length (an angle, a count) steps as the handle does.
 */
fun steppedLength(handle: Handle, length: Double, step: Double): Double {
    val rate = (handle.moves as? Moves.Numbers)?.terms?.firstOrNull()?.takeIf { it.writing == null && it.perMillimetre != 0.0 }
        ?.perMillimetre ?: 1.0
    return handle.length + stepped((length - handle.length) * rate, step) / rate
}
