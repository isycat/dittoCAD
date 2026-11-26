package dittocad.ui

import dittocad.kernel.math.Transform
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.evaluation.EditedList
import dittocad.model.evaluation.EditedMap
import dittocad.viewport.SceneBodies

/**
 * The other parts as a drawing drew them: [theirs], each part's bodies in the order of the parts, [bodies], all of them
 * in that order, and [sorted], which part each body is of. Carried on to the next drawing ([again]) where only some
 * parts were made anew or placed elsewhere since, as at a drag's step: those alone are drawn again and put in their
 * places, and no other part is looked at (PERF-60).
 */
internal class OthersKept private constructor(
    private val source: Source,
    val theirs: List<TheirBodies>,
    val bodies: SceneBodies,
    val sorted: OthersSorted,
    // Where each part's bodies stand among [theirs]: found once for every drawing carried on from these.
    private val places: Lazy<Map<PartId, Int>>,
) {
    /**
     * What other parts are drawn from: the document's [parts], the part [seenAs], where the view stands [from], the
     * evaluation that [evaluated] them, and the joints' [placements].
     */
    class Source(
        val parts: List<Part>,
        val seenAs: PartId,
        val from: Transform,
        val evaluated: Evaluated,
        val placements: Map<PartId, Transform>,
    ) {
        /** The parts that may be drawn otherwise from this than from [was]; null where that is not known. */
        fun changedSince(was: Source): Set<PartId>? {
            if (parts !== was.parts || seenAs != was.seenAs || from != was.from) return null
            val made = evaluated.partsChangedSince(was.evaluated) ?: return null
            val placed = if (placements === was.placements) emptySet() else (placements as? EditedMap)?.changedSince(was.placements)
            return (made + (placed ?: return null)) - seenAs
        }
    }

    /**
     * These drawn again from [now], each part [theirsOf] gives anew: only the parts made anew or placed elsewhere since
     * are asked for, each put where it stood. Null where that is not known, or a part's bodies drawn so are not as many,
     * or not the same ones, as before: then every part is drawn.
     */
    fun again(now: Source, theirsOf: (PartId) -> TheirBodies): OthersKept? {
        val changed = now.changedSince(source) ?: return null
        val (theirs, replaced) = replacing(changed, theirsOf) ?: return null
        val bodies = if (replaced.isEmpty()) this.bodies else this.bodies.patched(replaced.flatMap { it.second.bodies }) ?: return null
        val sorted = if (replaced.all { (was, drawn) -> was.scene === drawn.scene }) sorted else sorted.with(replaced)
        return OthersKept(now, theirs, bodies, sorted, places)
    }

    // [theirs] with each of [changed] as [theirsOf] gives it, and each one so drawn anew with what it was; null where one
    // is not among them, or is drawn with another number of bodies.
    private fun replacing(
        changed: Set<PartId>,
        theirsOf: (PartId) -> TheirBodies,
    ): Pair<List<TheirBodies>, List<Pair<TheirBodies, TheirBodies>>>? {
        var theirs = this.theirs
        val replaced = ArrayList<Pair<TheirBodies, TheirBodies>>(changed.size)
        for (part in changed) {
            val at = places.value[part] ?: return null
            val was = theirs[at]
            val drawn = theirsOf(part)
            if (drawn === was) continue
            if (drawn.bodies.size != was.bodies.size) return null
            theirs = EditedList.of(theirs).setting(at, drawn)
            replaced += was to drawn
        }
        return theirs to replaced
    }

    companion object {
        /** [theirs], [bodies] and [sorted] as drawn from [source]. */
        fun of(source: Source, theirs: List<TheirBodies>, bodies: SceneBodies, sorted: OthersSorted): OthersKept {
            val places =
                lazy { HashMap<PartId, Int>(theirs.size * 2).also { at -> theirs.forEachIndexed { i, their -> at[their.part] = i } } }
            return OthersKept(source, theirs, bodies, sorted, places)
        }
    }
}
