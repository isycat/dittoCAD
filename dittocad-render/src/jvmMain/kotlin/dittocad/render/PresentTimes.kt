package dittocad.render

/**
 * When each frame reached the surface, and when the window gave the state it shows: the last [capacity] of them, for a
 * check that measures how evenly the model's frames came and how late each was after what it shows was asked for.
 * Recorded on the frames' thread, read on the window's.
 */
class PresentTimes(private val capacity: Int = CAPACITY) {
    private val presented = LongArray(capacity)
    private val given = LongArray(capacity)
    private val begun = LongArray(capacity)
    private var count = 0L

    /**
     * A frame reached the surface at [at], showing what the window gave at [givenAt], begun on the frames' thread at
     * [began], all by System.nanoTime.
     */
    @Synchronized
    fun record(at: Long, givenAt: Long, began: Long = at) {
        val slot = (count % capacity).toInt()
        presented[slot] = at
        given[slot] = givenAt
        begun[slot] = began
        count++
    }

    /**
     * The pace of the frames presented at or after [start], measured against a screen refreshed every [period]
     * nanoseconds; where more were presented than are kept, of the last kept.
     */
    @Synchronized
    fun since(start: Long, period: Long): Pace {
        val kept = minOf(count, capacity.toLong()).toInt()
        val first = count - kept
        val at = ArrayList<Long>()
        val asked = ArrayList<Long>()
        val making = ArrayList<Long>()
        for (index in first until count) {
            val slot = (index % capacity).toInt()
            if (presented[slot] >= start) {
                at += presented[slot]
                asked += given[slot]
                making += presented[slot] - begun[slot]
            }
        }
        return Pace.of(at, asked, period, dropped = count > capacity && at.size == kept, making = making)
    }

    /** When the first frame begun at or after [start] reached the surface, by System.nanoTime; null where none has yet. */
    @Synchronized
    fun firstBegunSince(start: Long): Long? {
        val kept = minOf(count, capacity.toLong()).toInt()
        return (count - kept until count).map { (it % capacity).toInt() }.filter { begun[it] >= start }.minOfOrNull { presented[it] }
    }

    private companion object {
        /** Ten seconds at a 240 Hz screen, with room. */
        const val CAPACITY = 4096
    }
}

/** Of some waits, in nanoseconds: the one in the [middle], the one the slowest 1% are [low] from, and the [worst]. */
class Spread(val middle: Long, val low: Long, val worst: Long) {
    companion object {
        private const val LOW_SHARE = 0.99

        /** The spread of [waits]; all 0 where there are none. */
        fun of(waits: List<Long>): Spread {
            val sorted = waits.sorted()
            return Spread(
                sorted.getOrElse(sorted.size / 2) { 0L },
                sorted.getOrElse((sorted.size * LOW_SHARE).toInt()) { 0L },
                sorted.lastOrNull() ?: 0L,
            )
        }
    }
}

/**
 * The refreshes [missed] where frames came further apart than a refresh and a half, and of them those [windowMissed]
 * where the window's states themselves came as far apart: the window's thread was late, or nothing changed.
 */
class Misses(val missed: Int, val windowMissed: Int)

/**
 * How evenly frames reached the screen: how many [frames]; the [waits] between two; the refreshes missed ([misses]); how long after the window gave a state it
 * reached the screen, its [latency]; how long each took to make and present on the frames' thread, [making]; whether
 * frames older than those kept were [dropped].
 */
class Pace(val frames: Int, val waits: Spread, val misses: Misses, val latency: Spread, val making: Spread, val dropped: Boolean) {
    companion object {
        /** The pace of frames presented at [at] showing states given at [given], by a screen refreshed every [period]. */
        fun of(at: List<Long>, given: List<Long>, period: Long, dropped: Boolean = false, making: List<Long> = emptyList()): Pace {
            var missed = 0
            var windowMissed = 0
            for (index in 1 until at.size) {
                val wait = at[index] - at[index - 1]
                // As FrameStats counts: over a refresh and a half missed one at least; each further refresh, one more.
                if (period <= 0 || wait <= period + period / 2) continue
                val skipped = ((wait + period / 2) / period - 1).toInt()
                missed += skipped
                if (given[index] - given[index - 1] > period + period / 2) windowMissed += skipped
            }
            return Pace(
                frames = at.size,
                waits = Spread.of((1 until at.size).map { at[it] - at[it - 1] }),
                misses = Misses(missed, windowMissed),
                latency = Spread.of(at.indices.map { at[it] - given[it] }),
                making = Spread.of(making),
                dropped = dropped,
            )
        }
    }
}
