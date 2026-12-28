package dittocad.model.evaluation

import dittocad.kernel.math.Aabb
import dittocad.model.document.BodyId
import dittocad.model.document.ElementId
import dittocad.model.document.FeatureId

/**
 * One step after the step edited last, as an evaluation that went through it found it: the result [feature] applied
 * saw [seen], made the volumes [made] and took away [removed], and was [troubled] where it failed or said a problem.
 */
internal class LaterStep(
    val feature: FeatureId,
    val seen: List<Seen>,
    val made: Set<BodyId>,
    val removed: List<BodyId>,
    val troubled: Boolean,
    /** Whether it took an element in, taken in anew alone where a change reaches it. */
    val takingIn: Boolean = false,
    /** Each volume it touched as it stood just before it applied; none for a volume it made new. */
    val before: Map<BodyId, StoodAs?> = emptyMap(),
) {
    val touched: Set<BodyId> get() = if (removed.isEmpty()) made else made + removed

    /** The element it took in, where it took one in. */
    val element: ElementId? get() = if (takingIn) ElementId(feature.value) else null

    /** The step of the order it is. */
    val orderStep: OrderStep get() = element?.let(OrderStep::Include) ?: OrderStep.Apply(feature)

    /** Whether [again], this step applied anew, wrote what this did: the same volumes made and taken away, no problem. */
    fun writesAs(again: LaterStep): Boolean = !again.troubled && again.made == made && again.removed == removed
}

/**
 * What the steps after the step edited last saw of the volumes and touched, step by step, as an evaluation that went
 * through them found ([Through]), with the steps that read or touch each volume and the last that touches it: told for
 * a change of the edited step's volumes which of them read it, and those alone taken up again ([takeUp]). A body read
 * by its cache identity is looked up by its id; what holds of every volume but those met, as a cut's clearance does, is
 * held against the volumes changed; what reads how far all of them reach is held against a box they lie in as they
 * stand in its turn; an element taken in is taken in anew alone like any step.
 */
internal class Later {
    private val steps = ArrayList<LaterStep>()
    private val byFeature = LinkedHashMap<FeatureId, Int>()
    private val readers = LinkedHashMap<BodyId, MutableList<Int>>()
    private val lastTouching = LinkedHashMap<BodyId, Int>()
    private val touching = LinkedHashMap<BodyId, MutableList<Int>>()
    private val beside = ArrayList<Int>()

    /**
     * A later step applied a result of [feature] that saw [seen] and [made] what it made, the volumes it touched standing
     * as [before] says just before.
     */
    fun saw(feature: FeatureId, seen: List<Seen>, made: Computed, before: Map<BodyId, StoodAs?>) {
        val troubled = made.outcome is FeatureOutcome.Failed || made.problems.isNotEmpty()
        byFeature[feature] = noted(LaterStep(feature, seen, made.bodies.keys, made.removed, troubled, before = before))
    }

    /**
     * A later step took [element] in, seeing [seen] of the volumes there, by its links and as it acted with its volume,
     * and touching those [touched] names, each standing as [before] says just before; [troubled] where what it made or
     * did failed or said a problem.
     */
    fun tookIn(element: ElementId, seen: List<Seen>, touched: Set<BodyId>, troubled: Boolean, before: Map<BodyId, StoodAs?>) {
        val step = FeatureId(element.value)
        byFeature[step] = noted(LaterStep(step, seen, touched, emptyList(), troubled, takingIn = true, before = before))
    }

    // [step] noted after those before it, with the volumes it reads and touches: its place.
    private fun noted(step: LaterStep): Int {
        val at = steps.size
        steps += step
        step.touched.forEach { id ->
            reader(id, at)
            lastTouching[id] = at
            touching.getOrPut(id, ::ArrayList) += at
        }
        // Which volumes there are ([Seen.Ids]) is the same where the edit makes and removes the same.
        step.seen.forEach { if (it is Seen.Is) reader(it.id, at) }
        if (step.seen.any { it is Seen.Apart || it is Seen.Only || it is Seen.Measured }) beside += at
        return at
    }

    private fun reader(id: BodyId, at: Int) {
        val of = readers.getOrPut(id, ::ArrayList)
        if (of.lastOrNull() != at) of += at
    }

    /** The one step this saw, where it saw exactly one. */
    fun only(): LaterStep? = steps.singleOrNull()

    /**
     * Takes up again, in their order, the later steps that a change of the volumes [changed] reaches, and no other: each
     * that reads or touches a volume changed so far, or [neededBy] the order to come after a step taken up (the edited
     * one, [edited], first), or that looked past volumes one changed now reaches ([holding] told so), is applied anew by
     * [again], told the volumes changed so far and the box it measures; what it touches is changed in turn. Every other
     * step stands as it did. A step that measured the box all the volumes lie in stands only where [holding] finds a box
     * they lie in in its turn that it measures as it did. False where the steps cannot be taken up so and must be gone
     * through: a step to take up read what is not as it was in its turn (which volumes there are, how far they reach, a
     * volume a step after it touches), was troubled, or applied anew writes other volumes than it did.
     */
    fun takeUp(
        changed: MutableSet<BodyId>,
        edited: FeatureId,
        neededBy: (FeatureId) -> List<FeatureId>,
        holding: StillHolds,
        again: (LaterStep, Set<BodyId>, Aabb?) -> LaterStep?,
    ): Boolean = TakingUp(changed, neededBy, holding, again).all(edited)

    /**
     * Takes up again the steps of the features [edited] in place, each applied anew by [again] as in its turn, and in
     * their order every step that reads or touches what one changed, as [takeUp] does after one edited step: false
     * where they cannot be taken up so, an edited step reading what is not as it was in its turn or writing other
     * volumes than it did.
     */
    fun takeUpEdited(
        edited: List<FeatureId>,
        changed: MutableSet<BodyId>,
        neededBy: (FeatureId) -> List<FeatureId>,
        holding: StillHolds,
        again: (LaterStep, Set<BodyId>, Aabb?) -> LaterStep?,
        within: (ElementId) -> Set<BodyId>? = { null },
    ): Boolean = TakingUp(changed, neededBy, holding, again, within).allOf(edited)

    /** The steps taken up so far for [Later.takeUp], those waiting in their order, and the volumes [changed] so far. */
    private inner class TakingUp(
        private val changed: MutableSet<BodyId>,
        private val neededBy: (FeatureId) -> List<FeatureId>,
        private val holding: StillHolds,
        private val again: (LaterStep, Set<BodyId>, Aabb?) -> LaterStep?,
        private val within: (ElementId) -> Set<BodyId>? = { null },
    ) {
        private val pending = Heap<Int>(naturalOrder())
        private val queued = LinkedHashSet<Int>()
        private val needed = LinkedHashSet<Int>()

        fun all(edited: FeatureId): Boolean {
            wrote(changed, -1)
            beside.forEach(::queue)
            return need(edited) && drained()
        }

        // The steps of [edited] taken up in their turns, with all they reach.
        fun allOf(edited: List<FeatureId>): Boolean {
            beside.forEach(::queue)
            return edited.all { feature ->
                byFeature[feature]?.also { at ->
                    needed += at
                    queue(at)
                } != null
            } && drained()
        }

        // Each step waiting taken up in its order: false where one cannot be.
        private fun drained(): Boolean {
            var going = true
            while (going && pending.isNotEmpty()) going = next(pending.pop())
            return going
        }

        // The step at [at] taken up where the change reaches it: false where it cannot be.
        private fun next(at: Int): Boolean {
            val step = steps[at]
            val measured = step.seen.filterIsInstance<Seen.Measured>()
            val reach = if (measured.isEmpty()) null else boxIn(measured, at) ?: return false
            val box = reach?.most
            if (!reaches(step, at)) return true
            return (editedWithin(step, at) || takenAnew(step, at, box, reach)) && need(step.feature)
        }

        private fun takenAnew(step: LaterStep, at: Int, box: Aabb?, reach: Between?): Boolean {
            if (holding.putsBack) putBack(step, at)
            val applied = if (takesUp(step, at, step)) again(step, changed, box) else null
            val taken = applied != null && step.writesAs(applied) && takesUp(applied, at, step, reach)
            if (taken) {
                changed += applied.touched
                wrote(applied.touched, at)
            }
            return taken
        }

        // An element read by nothing outside it, taken up by its own steps alone.
        private fun editedWithin(step: LaterStep, at: Int): Boolean {
            val alone = !step.troubled && step.seen.isEmpty() && changed.isEmpty()
            val written = step.element?.takeIf { alone && at in needed }?.let(within) ?: return false
            changed += written
            wrote(written, at)
            return true
        }

        /**
         * A box all the volumes lie in as they stand in the turn of the step at [at], where what it [measured] of them
         * comes to what it did then: none where it does not, or the volumes changed are not as they were then before it.
         */
        private fun boxIn(measured: List<Seen.Measured>, at: Int): Between? = holding.box(measured, changed) { id -> stoodAt(id, at) }

        /**
         * How volume [id] stood in the turn of the step at [at] as the evaluation gone through found it, where that step or
         * one after it touched it: the box it lay in just before the first such step, none where it was not there yet
         * ([Stood]); null where none did, so it stood then as the evaluation left it.
         */
        private fun stoodAt(id: BodyId, at: Int): Stood? {
            val after = touching[id]?.firstOrNull { it >= at } ?: return null
            return Stood(steps[after].before[id]?.volume?.bounds)
        }

        /**
         * Each volume [step], at [at], reads or touches that a step after it touched, and no step taken up changed so far,
         * put back as it stood in its turn: changed, so the steps after it that touched it make it again; and each it read
         * and made again itself, as a cutting plane does a volume it splits, put back as it found it. One it made new
         * stands as it is, which it makes anew; one not there in its turn that a later step made is not put back, and the
         * step is not taken up.
         */
        private fun putBack(step: LaterStep, at: Int) {
            val read = step.seen.mapNotNull { (it as? Seen.Is)?.id }
            val remade = read.filter { it in step.touched }
            (step.touched + read).filter { it !in changed && ((lastTouching[it] ?: at) > at || it in remade) }.forEach { id ->
                val touchers = touching.getValue(id)
                val first = touchers.first { it >= at }
                val stand = steps[first].before[id]
                if (stand != null || first == at) {
                    stand?.let { holding.standAs(id, it) }
                    changed += id
                    touchers.filter { it > at }.forEach(::queue)
                }
            }
        }

        // Whether the change reaches [step], at [at]: it is needed, touches a volume changed, or no longer holds what it saw.
        private fun reaches(step: LaterStep, at: Int): Boolean = at in needed || step.touched.any { it in changed } ||
            !step.seen.all { it is Seen.Measured || holding.holds(it, changed) }

        private fun queue(at: Int) {
            if (queued.add(at)) pending.push(at)
        }

        private fun wrote(ids: Collection<BodyId>, after: Int) = ids.forEach { id -> readers[id]?.forEach { if (it > after) queue(it) } }

        private fun need(of: FeatureId): Boolean = neededBy(of).all { feature ->
            byFeature[feature]?.also { at ->
                needed += at
                queue(at)
            } != null
        }

        /**
         * Whether [step], at [at], applied anew among the volumes as the evaluation's end left them, with those changed
         * as they are now, makes what it would in its turn, [was] being what it saw then: none of the volumes it read or
         * touched is touched by a step after it but where changed since, and the volumes there were those of its turn.
         * What it looked past, as a cut does the volumes clear of it, holds of those after its turn too where it writes
         * as it did: one that reached into it would have been read, or written. A volume it read and wrote is as it left
         * it, not as it found it, but where written anew since.
         */
        private fun takesUp(step: LaterStep, at: Int, was: LaterStep, reach: Between? = null): Boolean = !step.troubled &&
            step.touched.all { standsFor(it, at) } && step.seen.all { seen ->
                when (seen) {
                    is Seen.Is -> standsFor(seen.id, at) && (seen.id !in was.touched || seen.id in changed)
                    is Seen.Apart, is Seen.Only -> true
                    is Seen.Ids -> seen in was.seen
                    // Measured otherwise, as from a face the edit moved: what it measures in the box all the volumes lie in at
                    // most in its turn, it measures in the box they lie in at least, so in the box between, theirs.
                    is Seen.Measured -> was.seen.any { it is Seen.Measured && it.toString() == seen.toString() } ||
                        (reach != null && seen.holdsIn(reach.least))
                }
            }

        private fun standsFor(id: BodyId, at: Int) = id in changed || (lastTouching[id] ?: at) <= at
    }
}

/**
 * What still holds, for [Later.takeUp], of what a later step saw: [holds], [seen] beside the volumes changed; [box], a
 * box all the volumes lie in as they stand in its turn where what it [measured][box] of them comes to what it did then.
 */
internal interface StillHolds {
    fun holds(seen: Seen, changed: Set<BodyId>): Boolean

    /** Whether a volume a step taken up reads may be put back as it stood in its turn ([standAs]). */
    val putsBack: Boolean

    /** Volume [id] put back as it stood, [stand]. */
    fun standAs(id: BodyId, stand: StoodAs)

    /** [stood] tells how a changed volume stood in the step's turn where it stood otherwise than the evaluation left it. */
    fun box(measured: List<Seen.Measured>, changed: Set<BodyId>, stood: (BodyId) -> Stood?): Between?
}

/** The box all the volumes lie in in a step's turn lies between [least] and [most]. */
internal class Between(val most: Aabb, val least: Aabb)

/** A volume as it stood in a step's turn, [volume], read by its cache identity [identity]. */
internal class StoodAs(val volume: Volume, val identity: String?)

/** The box a volume lay in in a step's turn, [bounds]; none where it was not there then. */
internal class Stood(val bounds: Aabb?)

/**
 * What one step wrote into a ledger's maps, by map: the keys it gave a value, took away or added, and how many problems
 * it added. Two results of a step that write the same keys leave every later step's keys where they were.
 */
internal data class Writes(val keys: List<Set<Any?>>, val problems: Int)
