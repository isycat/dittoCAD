package dittocad.model.evaluation

import dittocad.model.document.BodyId
import dittocad.model.document.Part

/**
 * How the volumes of a scope stand, as its steps apply, to a state they were in before: [base], a state some earlier
 * evaluation went through, and the volumes that may be other than they were in it, [changed]; null once that is not
 * known. A step that last applied in the state [base] carries both on: to the state it left then, less what the same
 * result touched, or with all that either result touched where it is another; a step never applied before leaves the
 * base and adds what it touched. A step that last applied in another state, as one an edit gave another place or one
 * after a step taken away, carries them on from that state, the volumes that differ between it and [base] added
 * ([Steps.between]). So a result that held in a state before need be held only against the volumes changed since
 * ([Seen.holdsBeside]), however many there are: after an edit, each later step looks at what the edit changed and no
 * more.
 */
internal class Lineage(private val steps: Steps) {
    var base = 0
        private set

    var changed: MutableSet<BodyId>? = HashSet()
        private set

    /** This as it stands, for a scope begun where it stands to go on from ([take]). */
    fun copy(): Lineage = Lineage(steps).also { it.take(this) }

    /** Stands as [other] does, each going on apart from there. */
    fun take(other: Lineage) {
        base = other.base
        changed = other.changed?.let(::HashSet)
    }

    /** The volumes that may differ now from how they were in state [state]; null where that is not known. */
    fun besideFor(state: Int): Set<BodyId>? = changed?.let { changed ->
        if (state == base) changed else steps.between(base, state)?.let { changed + it }
    }

    /** [step] applied the result that [leads], taking the volumes from state [from] to state [to] and touching those [touched] names. */
    fun applied(step: OrderStep, leads: Leads, from: Int, to: Int, touched: () -> Set<BodyId>) {
        val last = steps[step]
        val same = last != null && last.leads === leads
        val now = if (last != null && same) last.touched else touched()
        val changed = changed
        val apart = last?.let { if (it.from == base) emptySet() else steps.between(base, it.from) }
        when {
            changed == null -> Unit
            last == null -> changed += now
            apart == null -> this.changed = null
            else -> {
                changed += apart
                base = last.to
                if (same) {
                    changed -= now
                } else {
                    changed += now
                    changed += last.touched
                }
            }
        }
        steps[step] = Steps.Applied(leads, now, from, to)
        steps.went(from, to, now)
    }
}

/**
 * What each step of a part applied when it last did, the volumes that touched, and the states it took them from and to;
 * and the states the volumes went through, each made once from one state by one result, so they form a tree from the
 * state of no volume, and the volumes that differ between two states are those touched on the way from one to the other.
 */
internal class Steps {
    class Applied(val leads: Leads, val touched: Set<BodyId>, val from: Int, val to: Int)

    // A state but the first: the state it was made from, the volumes touched on the way and how far it lies from the first.
    private class Made(val from: Int, val touched: Set<BodyId>, val depth: Int)

    private val last = HashMap<OrderStep, Applied>()

    private val made = HashMap<Int, Made>()

    operator fun get(step: OrderStep): Applied? = last[step]

    operator fun set(step: OrderStep, applied: Applied) {
        last[step] = applied
    }

    /** Notes that state [to] was made from state [from], touching those [touched] names. */
    fun went(from: Int, to: Int, touched: Set<BodyId>) {
        if (to == from || to in made) return
        val depth = depthOf(from) ?: return
        made[to] = Made(from, touched, depth + 1)
    }

    /** The volumes that may differ between states [a] and [b]: those touched on the way between them; null where not known. */
    fun between(a: Int, b: Int): Set<BodyId>? {
        val differ = HashSet<BodyId>()
        var one = a
        var other = b
        while (one != other) {
            val first = depthOf(one) ?: return null
            val second = depthOf(other) ?: return null
            if (first >= second) {
                val up = made.getValue(one)
                differ += up.touched
                one = up.from
            }
            if (second >= first) {
                val up = made.getValue(other)
                differ += up.touched
                other = up.from
            }
        }
        return differ
    }

    private fun depthOf(state: Int): Int? = if (state == FIRST) 0 else made[state]?.depth

    /**
     * Forgets the steps [part] no longer has, once they are most of what is kept, and every state no step was last
     * applied from or to, nor lies on the way to one: what is kept grows with the part, not with the edits made.
     */
    fun keepFor(part: Part) {
        // States are forgotten once they have doubled since last time, so an edit pays for the few it made, not for all kept.
        if (made.size <= 2 * keptAfter + SPARE) return
        if (last.size > 2 * (part.features.size + part.elements.size) + SPARE) {
            last.keys.retainAll { step ->
                when (step) {
                    is OrderStep.Apply -> part.featureOrNull(step.feature) != null
                    is OrderStep.Include -> step.element in part.elementsById
                }
            }
        }
        val wanted = HashSet<Int>()
        last.values.forEach { applied ->
            listOf(applied.from, applied.to).forEach { start ->
                generateSequence(start) { made[it]?.from }.takeWhile { it != FIRST && wanted.add(it) }.count()
            }
        }
        made.keys.retainAll(wanted)
        keptAfter = made.size
    }

    // How many states were kept after they were last forgotten.
    private var keptAfter = 0

    private companion object {
        const val SPARE = 16

        // The state of no volume, the first of every scope.
        const val FIRST = 0
    }
}
