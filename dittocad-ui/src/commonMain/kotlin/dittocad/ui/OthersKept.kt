package dittocad.ui

import dittocad.kernel.math.Transform
import dittocad.model.document.Part
import dittocad.model.document.PartId
import dittocad.model.evaluation.EditedList
import dittocad.model.evaluation.EditedMap
import dittocad.viewport.SceneBodies

/**
 * Every part as a drawing drew them among the others: [theirs], each part's bodies in the order of the parts, [bodies],
 * all of them in that order, and [sorted], which part each body is of. The part seen as is among them too, where the
 * assembly places it, set aside while it is drawn as the scene's own ([asideOf]): so they are the same whichever part is
 * opened, and a part opened or left draws none of them again (PERF-67). Carried on to the next drawing ([again]) where only some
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
    // Where each part's bodies start among [bodies], by its place among [theirs], and past the last: found once for
    // every drawing carried on from these, each part drawn again with as many bodies as before.
    private val starts: Lazy<IntArray>,
) {
    /** [part]'s bodies as drawn among the others; null where it is not among them. */
    fun theirsOf(part: PartId): TheirBodies? = places.value[part]?.let(theirs::get)

    /** The places among [bodies] of [part]'s. */
    fun asideOf(part: PartId): IntRange = places.value[part]?.let { at -> starts.value[at] until starts.value[at + 1] } ?: IntRange.EMPTY

    /**
     * What other parts are drawn from: the document's [parts], the part [seenAs], the evaluation that [evaluated] them,
     * and the joints' [placements]. Not where the view stands: they stand where the assembly places them.
     */
    class Source(
        val parts: List<Part>,
        val seenAs: PartId,
        val evaluated: Evaluated,
        val placements: Map<PartId, Transform>,
        private val byId: Map<PartId, Part> = emptyMap(),
    ) {
        /**
         * The parts that may be drawn otherwise from this than from [was]; null where that is not known. The part seen as
         * is set aside, drawn as the scene's own: drawn again among the others once another part is seen as, so each
         * step of its edit draws none of it twice.
         */
        fun changedSince(was: Source): Set<PartId>? {
            val edited = editedSince(was) ?: return null
            val made = (evaluated.partsChangedSince(was.evaluated) ?: return null) + edited
            val placed = if (placements === was.placements) emptySet() else (placements as? EditedMap)?.changedSince(was.placements)
            val changed = made + (placed ?: return null) - seenAs
            return if (was.seenAs == seenAs) changed else changed + was.seenAs
        }

        /**
         * The parts the document's list has anew since [was]'s, each where it stood: an edit of one part sets it alone
         * in the list, every step of a chamfer's drag so, and every part was drawn again for it (the RC buggy, 2026-11-27).
         * Null where the list was made anew otherwise, or a part stands where another stood.
         */
        private fun editedSince(was: Source): Set<PartId>? {
            if (parts === was.parts) return emptySet()
            val places = (parts as? EditedList<Part>)?.changedSince(was.parts) ?: return editedApart(was)
            return places.mapTo(HashSet(places.size)) { at ->
                parts[at].id.takeIf { at < was.parts.size && was.parts[at].id == it } ?: return null
            }
        }

        // Many edits apart, as an undo's document is: the parts by id tell which differ, where none came or went.
        private fun editedApart(was: Source): Set<PartId>? {
            if (parts.size != was.parts.size) return null
            // Which differ is the same asked either way: an undo goes back to the map the shown one was edited from.
            val changed = (byId as? EditedMap<PartId, Part>)?.changedFrom(was.byId)
                ?: (was.byId as? EditedMap<PartId, Part>)?.changedFrom(byId)
                ?: return null
            return changed.takeIf { ids -> ids.all { it in byId && it in was.byId } }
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
        return OthersKept(now, theirs, bodies, sorted, places, starts)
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
        /**
         * [theirs], [bodies] and [sorted] as drawn from [source]: where each part's bodies stand found as for [was] where
         * it drew the very same, as each step of an edit of the part seen as does.
         */
        fun of(source: Source, theirs: List<TheirBodies>, bodies: SceneBodies, sorted: OthersSorted, was: OthersKept? = null): OthersKept {
            if (was != null && was.theirs === theirs) return OthersKept(source, theirs, bodies, sorted, was.places, was.starts)
            val places =
                lazy { HashMap<PartId, Int>(theirs.size * 2).also { at -> theirs.forEachIndexed { i, their -> at[their.part] = i } } }
            val starts = lazy { theirs.runningFold(0) { at, their -> at + their.bodies.size }.toIntArray() }
            return OthersKept(source, theirs, bodies, sorted, places, starts)
        }
    }
}
