package dittocad.kernel.geometry

import kotlin.concurrent.atomics.AtomicLong
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * A count of work done on one surface or curve, every bit of it however many threads do it at once: what a test counts
 * work by, the same on every machine. The first thread to count counts in a plain field of its own, as the work of a
 * surface is mostly asked by one thread; others count together, each step at once, so none is lost.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class WorkCounted {
    // None counted yet, the thread that counts alone, or [Many] once another counts too.
    private val counting = AtomicReference<Any?>(null)

    // Counted by the first thread alone; read once its work is done, as a test reads it.
    private var mine = 0L

    private class Many(val first: Any, val others: AtomicLong = AtomicLong(0L))

    /** The work counted so far. */
    val count: Long get() = mine + ((counting.load() as? Many)?.others?.load() ?: 0L)

    /** One more step of work, on this thread. */
    fun add() {
        val thread = evaluatingThread()
        while (true) {
            val now = counting.load()
            val alone = when {
                now === thread -> true
                now is Many -> now.first === thread
                now == null -> counting.compareAndSet(null, thread)
                else -> {
                    counting.compareAndSet(now, Many(now))
                    continue
                }
            }
            if (alone) {
                mine++
            } else if (now is Many) {
                now.others.fetchAndAdd(1L)
            } else {
                // Another thread came first: counted again as it stands now.
                continue
            }
            return
        }
    }
}
