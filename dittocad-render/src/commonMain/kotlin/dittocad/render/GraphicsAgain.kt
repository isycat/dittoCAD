package dittocad.render

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

/**
 * How long to wait before asking for graphics again, once they are lost or could not be had: not at all the first time,
 * as after a driver starts again, then twice as long each time, up to [LONGEST]. Graphics lost again soon after they were
 * given back count as not had, so a model that brings them down is not drawn over and over; once they have lasted
 * [LASTED], the next loss is a first one.
 */
class GraphicsAgain(private val clock: TimeSource = TimeSource.Monotonic) {
    private var asked = 0
    private var had: TimeMark? = null

    /** The graphics are there, from now on. */
    fun had() {
        had = clock.markNow()
    }

    /** The graphics are lost, or could not be had: how long to wait before asking for them again. */
    fun wait(): Duration {
        if (had?.let { it.elapsedNow() >= LASTED } == true) asked = 0
        had = null
        val wait = if (asked == 0) Duration.ZERO else (FIRST * (1 shl (asked - 1).coerceAtMost(DOUBLINGS))).coerceAtMost(LONGEST)
        asked++
        return wait
    }

    private companion object {
        val FIRST = 1.seconds
        val LONGEST = 1.minutes
        val LASTED = 1.minutes

        /** Past this many the wait is over [LONGEST] in any case. */
        const val DOUBLINGS = 6
    }
}
