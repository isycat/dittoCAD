package dittocad.kernel.diagnostics

/**
 * Whether the work the current thread is doing is still wanted, as whoever asked for it said ([wanting]): null where
 * nobody said. Deep loops that take no say of their own ask it ([stillWanted]), so work dropped stops within a step.
 */
internal expect fun ambientGoing(): (() -> Boolean)?

internal expect fun setAmbientGoing(going: (() -> Boolean)?)

/** [block], with [going] asked by every [stillWanted] within it on this thread. */
internal inline fun <T> wanting(noinline going: () -> Boolean, block: () -> T): T {
    val before = ambientGoing()
    setAmbientGoing(going)
    try {
        return block()
    } finally {
        setAmbientGoing(before)
    }
}

/** Stops the work where whoever asked for it ([wanting]) wants it no more. */
internal fun stillWanted() {
    val going = ambientGoing() ?: return
    if (!going()) throw DroppedException()
}
