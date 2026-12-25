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

// Whether its size shrinks as its face moves out: its lengths run up to nothing from below, never past it.
private val Handle.shrinks: Boolean get() = !free && length < 0.0

/** Whether [length] is one this handle can have: a size is never nothing or past it; a position goes anywhere. */
fun Handle.canBe(length: Double): Boolean = free || (length != 0.0 && (length < 0.0) == shrinks)

/** [length] kept at least [step] from nothing, where this handle sets a size, and within its reach. */
internal fun Handle.keptFromNothing(length: Double, step: Double): Double = within(
    when {
        free -> length
        shrinks -> length.coerceAtMost(-step)
        else -> length.coerceAtLeast(step)
    },
)

/** [length] with [more] added to the size, whichever way the size grows. */
internal fun Handle.larger(length: Double, more: Double): Double = if (shrinks) length - more else length + more
