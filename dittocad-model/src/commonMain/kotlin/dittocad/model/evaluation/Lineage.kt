package dittocad.model.evaluation

import dittocad.model.document.BodyId
import dittocad.model.document.Part

/**
 * How the volumes of a scope stand, as its steps apply, to a state they were in before: [base], a state some earlier
 * evaluation went through, and the volumes that may be other than they were in it, [changed]; null once that is not
 * known. A step that last applied in the state [base] carries both on: to the state it left then, less what the same
 * result touched, or with all that either result touched where it is another; a step never applied before leaves the
 * base and adds what it touched. So a result that held in [base] need be held only against the volumes changed since
 * ([Seen.holdsBeside]), however many there are: after an edit, each later step looks at what the edit changed and no
 * more.
 */
internal class Lineage(private val steps: Steps) {
    var base = 0
        private set

    var changed: MutableSet<BodyId>? = HashSet()
        private set

    /** [step] applied the result that [leads], taking the volumes from state [from] to state [to] and touching those [touched] names. */
    fun applied(step: OrderStep, leads: Leads, from: Int, to: Int, touched: () -> Set<BodyId>) {
        val last = steps[step]
        val same = last != null && last.leads === leads
        val now = if (last != null && same) last.touched else touched()
        val changed = changed
        when {
            changed == null -> Unit
            last == null -> changed += now
            last.from != base -> this.changed = null
            else -> {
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
    }
}

/** What each step of a part applied when it last did, the volumes that touched, and the states it took them from and to. */
internal class Steps {
    class Applied(val leads: Leads, val touched: Set<BodyId>, val from: Int, val to: Int)

    private val last = HashMap<OrderStep, Applied>()

    operator fun get(step: OrderStep): Applied? = last[step]

    operator fun set(step: OrderStep, applied: Applied) {
        last[step] = applied
    }

    /** Forgets the steps [part] no longer has, once they are most of what is kept. */
    fun keepFor(part: Part) {
        if (last.size <= 2 * (part.features.size + part.elements.size) + SPARE) return
        last.keys.retainAll { step ->
            when (step) {
                is OrderStep.Apply -> part.featureOrNull(step.feature) != null
                is OrderStep.Include -> step.element in part.elementsById
            }
        }
    }

    private companion object {
        const val SPARE = 16
    }
}
