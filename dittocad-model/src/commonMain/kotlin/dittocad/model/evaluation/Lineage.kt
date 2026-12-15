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

    var changed: MutableSet<BodyId>? = LinkedHashSet()
        private set

    /**
     * How the volumes stand to any earlier state is not known, and what each step last applied stays where it is: each
     * step taken up again stands to the evaluation it was kept from ([asInTurnOf], [appliedInTurn]).
     */
    fun pinned() {
        changed = null
        pinned = true
    }

    private var pinned = false

    /** This as it stands, for a scope begun where it stands to go on from ([take]). */
    fun copy(): Lineage = Lineage(steps).also { it.take(this) }

    /** Stands as [other] does, each going on apart from there. */
    fun take(other: Lineage) {
        base = other.base
        changed = other.changed?.let(::LinkedHashSet)
    }

    /** Whether a step taken up again applies as in its turn, this [pinned] ([asInTurnOf]). */
    var inTurn = false
        private set

    /** The volumes that may differ now from how they were in state [state]; null where that is not known. */
    fun besideFor(state: Int): Set<BodyId>? = changed?.let { changed ->
        when {
            state == base -> changed
            // A result taken up in an earlier turn of the same step lies one state from it ([appliedInTurn], [Steps.tookUp]).
            else -> steps.between(base, state)?.let { changed + it }
        }
    }

    /**
     * Runs [apply] standing to the state [step] last applied from, [changed] the volumes that may differ from it now: a
     * step taken up again ([Later.takeUp]) holds what it saw in its turn against those alone. Then stands as before,
     * with what the step touched, then and now, changed too.
     */
    fun <T> asInTurnOf(step: OrderStep, changed: Set<BodyId>, apply: () -> T): T {
        val last = steps[step] ?: return apply()
        val wasBase = base
        val wasChanged = this.changed
        base = last.from
        this.changed = LinkedHashSet(changed)
        inTurn = pinned
        return apply().also {
            inTurn = false
            base = wasBase
            this.changed = wasChanged?.apply {
                addAll(last.touched)
                steps[step]?.let { addAll(it.touched) }
            }
        }
    }

    /**
     * A step taken up again in its turn ([inTurn]) applied the result that [leads] from state [from], touching those
     * [touched] names: [leads] as from a state told from the one the step last applied from by the volumes changed since,
     * so the next taking up of it holds the result against those alone, once all are [held]; the volumes taken from
     * [from] to a [fresh] state by what it touched. What the step last applied stays as it was, for the next to stand as
     * this did. The state it leaves.
     */
    fun appliedInTurn(step: OrderStep, leads: Leads, from: Int, touched: () -> Set<BodyId>, fresh: () -> Int): Int {
        val turn = fresh()
        val now = touched()
        turns += Turn(step, base, turn, LinkedHashSet(changed.orEmpty()), leads.on(turn, fresh), now)
        val to = fresh()
        steps.went(from, to, now)
        return to
    }

    /**
     * The steps taken up in their turns ([appliedInTurn]) each made what it would have then: each result held from now
     * on against the volumes changed since alone. Until then, as where they could not all be taken up, each is held
     * against every volume it saw.
     */
    fun held() {
        for (turn in turns) {
            steps.went(turn.base, turn.at, turn.changed)
            steps.went(turn.at, turn.to, turn.touched)
            steps.tookUp(turn.step, turn.to)
        }
        turns.clear()
    }

    // A step taken up in its turn: the state it stood to, the state told from it by the volumes changed since, and the state its result led to.
    private class Turn(val step: OrderStep, val base: Int, val at: Int, val changed: Set<BodyId>, val to: Int, val touched: Set<BodyId>)

    private val turns = ArrayList<Turn>()

    /** The volumes [written] were put in from elsewhere, taking the volumes from state [from] to state [to]. */
    fun wroteIn(written: Set<BodyId>, from: Int, to: Int) {
        changed?.addAll(written)
        steps.went(from, to, written)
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

    private val last = LinkedHashMap<OrderStep, Applied>()

    /** How many states [between] walked through, over this one's life: the few between the two asked of. */
    var walked = 0
        private set

    private val made = LinkedHashMap<Int, Made>()

    // The state each step's result last taken up in its turn led to ([Lineage.held]), kept with the way to it.
    private val tookUp = LinkedHashMap<OrderStep, Int>()

    /**
     * [step] was last taken up in its turn ([Lineage.appliedInTurn]), its result leading to state [to]: kept, with the
     * way there, so the next taking up of it finds that result a state or two from the one it last applied from.
     */
    fun tookUp(step: OrderStep, to: Int) {
        tookUp[step] = to
    }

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

    /**
     * The volumes that may differ between states [a] and [b]: those touched on the way between them; null where not known.
     */
    fun between(a: Int, b: Int): Set<BodyId>? {
        val differ = LinkedHashSet<BodyId>()
        var one = a
        var other = b
        while (one != other) {
            walked++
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
            val stands = { step: OrderStep ->
                when (step) {
                    is OrderStep.Apply -> part.featureOrNull(step.feature) != null
                    is OrderStep.Include -> step.element in part.elementsById
                }
            }
            last.keys.retainAll(stands)
            tookUp.keys.retainAll(stands)
        }
        val wanted = LinkedHashSet<Int>()
        last.values.map { listOf(it.from, it.to) }.plus(tookUp.values.map(::listOf)).forEach { states ->
            states.forEach { start ->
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
