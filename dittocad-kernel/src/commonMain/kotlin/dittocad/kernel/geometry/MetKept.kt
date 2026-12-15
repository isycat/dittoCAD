package dittocad.kernel.geometry

import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/**
 * The branches a surface was followed along where it meets others, by the surfaces that meet: read and added to from
 * any thread at once. The whole is written anew and put in place in one step, so a reader takes all of one or all of
 * the next, and no branch added at once by another is lost.
 */
@OptIn(ExperimentalAtomicApi::class)
internal class MetKept {
    private val kept = AtomicReference<Map<Set<Surface>, List<Curve>>>(emptyMap())

    /** The branches followed where [with] meet, earliest first. */
    fun of(with: Set<Surface>): List<Curve> = kept.load()[with].orEmpty()

    /** Keeps [branch], followed where [with] meet, with the latest of those before it: [keep] in all. */
    fun add(with: Set<Surface>, branch: Curve, keep: Int) {
        while (true) {
            val was = kept.load()
            val now = LinkedHashMap(was).apply { put(with, (was[with].orEmpty() + branch).takeLast(keep)) }
            if (kept.compareAndSet(was, now)) return
        }
    }
}
