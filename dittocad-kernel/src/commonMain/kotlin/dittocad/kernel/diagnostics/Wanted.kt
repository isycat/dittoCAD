package dittocad.kernel.diagnostics

/**
 * Whether the work the current thread is doing is still wanted, as whoever asked for it said ([wanting]): null where
 * nobody said. Deep loops that take no say of their own ask it ([stillWanted]), so work dropped stops within a step.
 */
internal expect fun ambientGoing(): (() -> Boolean)?

internal expect fun setAmbientGoing(going: (() -> Boolean)?)

/**
 * [block], with [going] asked by every [stillWanted] within it on this thread, and whatever was asked around it too:
 * work an outer caller dropped stays dropped inside work that has a say of its own.
 */
internal inline fun <T> wanting(noinline going: () -> Boolean, block: () -> T): T {
    val before = ambientGoing()
    setAmbientGoing(if (before == null) going else ({ before() && going() }))
    try {
        return block()
    } finally {
        setAmbientGoing(before)
    }
}

/** [block] on this thread, asking what the thread that handed it out asked ([going], read there by [ambientGoing]). */
internal inline fun <T> handedOn(noinline going: (() -> Boolean)?, block: () -> T): T = when (going) {
    null -> block()
    else -> wanting(going, block)
}

/** Stops the work where whoever asked for it ([wanting]) wants it no more. */
internal fun stillWanted() {
    val going = ambientGoing() ?: return
    if (!going()) throw DroppedException()
}

/** Whether whoever asked for the work on this thread ([wanting]) still wants it: true where nobody said. */
internal fun wantedStill(): Boolean = ambientGoing()?.invoke() != false

/**
 * [block], stopped within one step of any of the kernel's deep loops (a trace's walk, a nearest point's search) once
 * [going] says it is wanted no more: it then raises [DroppedException], which carries out of every failure kept, as
 * an evaluation that is cancelled or past its limit stops. Work run inside with a say of its own asks both.
 */
fun <T> whileStillWanted(going: () -> Boolean, block: () -> T): T = wanting(going, block)
