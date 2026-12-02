package dittocad.kernel.geometry

import dittocad.kernel.topology.Body
import dittocad.kernel.topology.heldAtRest
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.AtomicInt
import kotlin.concurrent.atomics.AtomicReference
import kotlin.concurrent.atomics.ExperimentalAtomicApi

/** What is worked out once and kept, and may be let go, to be worked out again, the same, when next asked for. */
internal interface Forgettable {
    fun forget()
}

/**
 * What was worked out since the document last came to rest and may be let go then: what searches read of surfaces'
 * shapes ([ShapeRead]), the surfaces and curves of volumes moved where an assembly places them, moved as each was
 * first read, and what was worked out of faces and kept with edges (their rims, drawings and sums). Let go at rest but those of the parts in use, it is worked out again, the same, when next asked for;
 * what the model holds, its own surfaces and curves, is never let go. Nothing is looked at that nothing worked out.
 *
 * Each is listed weakly, so one nothing else holds is collected with what holds it, and the list is swept of those gone
 * whenever it has doubled since it was last swept: it holds at most about twice those still held, however many are
 * worked out, where the app never comes to rest (a test, a bench) as where it does.
 */
@OptIn(ExperimentalAtomicApi::class)
object AtRest {
    private class Listed(val kept: Weak<Forgettable>, val next: Listed?)

    private val head = AtomicReference<Listed?>(null)

    // How many are listed, and how many were still held when it was last swept.
    private val listed = AtomicInt(0)
    private val held = AtomicInt(0)
    private val sweeping = AtomicBoolean(false)

    /** How many are listed, those let go by everything else and not swept yet among them: what a test counts. */
    internal val count: Int get() = listed.load()

    // How many of those listed sweeps have looked at, all told.
    private val looked = AtomicInt(0)

    /** How many of those listed the sweeps have looked at since the app started: what a test of their work counts. */
    internal val sweptOver: Int get() = looked.load()

    internal fun list(kept: Forgettable) {
        push(Weak(kept))
        // One sweeps at a time: sweeps racing each other each took a part of the list, so each counted few held, and the
        // next listing swept again, the whole list looked at again for nearly every one listed.
        if (listed.fetchAndAdd(1) + 1 > 2 * held.load() && sweeping.compareAndSet(false, true)) {
            try {
                sweep()
            } finally {
                sweeping.store(false)
            }
        }
    }

    private fun push(kept: Weak<Forgettable>) {
        while (true) {
            val was = head.load()
            if (head.compareAndSet(was, Listed(kept, was))) return
        }
    }

    // Those still held listed again, the rest dropped from the list.
    private fun sweep() {
        var at = head.exchange(null)
        var kept = 0
        var dropped = 0
        while (at != null) {
            if (at.kept.get() != null) {
                push(at.kept)
                kept++
            } else {
                dropped++
            }
            at = at.next
        }
        held.store(kept)
        listed.fetchAndAdd(-dropped)
        looked.fetchAndAdd(kept + dropped)
    }

    /**
     * Lets go of what was worked out since this was last asked, but what [kept]'s faces and edges hold, which stays
     * listed; how many were let go. Where nothing was worked out since, nothing is looked at, not even [kept]: an edit
     * that read no shape and moved nothing costs nothing here. Nothing is worked out here.
     */
    fun forgetAllBut(kept: () -> Iterable<Body>): Int {
        val first = head.exchange(null) ?: return 0
        val keep = HashSet<Forgettable>()
        for (body in kept()) body.heldAtRest(keep)
        return forget(first, keep)
    }

    /** Lets go of what was worked out since this was last asked, but [keep]; how many were let go. */
    internal fun forgetAllBut(keep: Set<Forgettable>): Int = head.exchange(null)?.let { forget(it, keep) } ?: 0

    private fun forget(first: Listed, keep: Set<Forgettable>): Int {
        var at: Listed? = first
        var forgotten = 0
        var left = 0
        var stays = 0
        while (at != null) {
            val one = at.kept.get()
            when {
                one == null -> Unit
                one in keep -> {
                    push(at.kept)
                    stays++
                }
                else -> {
                    one.forget()
                    forgotten++
                }
            }
            left++
            at = at.next
        }
        held.store(stays)
        listed.fetchAndAdd(stays - left)
        return forgotten
    }
}
