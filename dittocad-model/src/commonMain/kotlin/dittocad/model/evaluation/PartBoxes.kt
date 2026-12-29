package dittocad.model.evaluation

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.model.document.Document
import dittocad.model.document.PartId
import dittocad.model.document.stablePlaces

/**
 * Each part's box where it stands, and the pairs of parts whose boxes meet: the only pairs that may collide. Found again
 * for an edit only where the edit reached (change isolation): a part made as it was, standing where it stood, keeps its
 * box and every pair it was in, and only a part made anew or moved is held against the others' boxes.
 */
class PartBoxes private constructor(
    private val placed: Map<PartId, Placed>,
    private val read: Read,
    // The parts' boxes kept across edits, and each part's partners: the parts whose boxes meet its.
    private val space: PartSpace,
    private val partners: Map<PartId, Set<PartId>>,
    private val ordered: PartPairs<Pair<PartId, PartId>>,
    val changedPairs: ChangedPairs? = null,
) {
    private class Read(document: Document, val madeFrom: Map<PartId, *>?, val placedBy: Map<PartId, Transform>, previous: Read?) {
        private val parts = document.parts
        val order: Map<PartId, Int> =
            if (previous != null && previous.parts === parts) previous.order else document.partPlaces.stablePlaces()
        val reordered = previous?.let { order.changedFrom(it.order) }
    }

    /** The pairs of parts whose boxes meet, by their first parts' places, then their second's. */
    val pairs: List<Pair<PartId, PartId>> get() = ordered

    /** The pairs of changed parts, including pairs still meeting after the edit, in the old and new orders. */
    class ChangedPairs internal constructor(val previous: Map<Long, Pair<PartId, PartId>>, val current: Map<Long, Pair<PartId, PartId>>)

    /** A pair's document order key here, or null if either part is absent. */
    fun keyOf(pair: Pair<PartId, PartId>): Long? {
        val first = read.order[pair.first] ?: return null
        val second = read.order[pair.second] ?: return null
        return PartPairs.key(first, second)
    }

    internal val paired: Set<PartId> get() = partners.keys

    internal fun volumesOf(part: PartId): List<Volume> = placed.getValue(part).volumes

    /** How many pair entries were put in or taken out of the document order. */
    var pairsEdited: Int = 0
        private set

    /** A part's box [box] where [at] places it, as it was [made] (each evaluation the same object while the part is unchanged). */
    private class Placed(val made: Any, val at: Transform, bodies: Collection<Volume>) {
        val volumes = bodies.toList()
        val box = volumes.map { Interference.placedBox(it.placedBounds(), at) }.reduce(Aabb::union)

        /** Whether this is the part made as [made], standing at [at]. */
        fun standsAs(made: Any, at: Transform) = this.made === made && this.at == at
    }

    /** How many parts were held against the others' boxes to find these pairs: work, counted. */
    var partsHeld: Int = 0
        private set

    /** How many kept boxes the parts held met, before each pair's own boxes were compared: work, counted. */
    var boxesMet: Int = 0
        private set

    companion object {
        /**
         * [document]'s parts placed as [placements] says, each made as [madeOf] says with the bodies [bodiesOf] gives
         * it, and the pairs whose boxes meet, from what [before] found where it can: the pairs of parts neither made
         * anew nor moved since are [before]'s. Where the parts are made as [made] says and placed by [placements],
         * edits ([EditedMap]) of what [before]'s were made as and placed by, only the parts those changed, added and taken
         * away among them, are looked at ([again]).
         */
        fun of(
            document: Document,
            madeOf: (PartId) -> Any,
            bodiesOf: (PartId) -> Collection<Volume>,
            placements: Map<PartId, Transform>,
            before: PartBoxes? = null,
            made: Map<PartId, *>? = null,
        ): PartBoxes {
            val now = Read(document, made, placements, before?.read)
            if (before != null && made != null && now.reordered != null) {
                val moved = placements.changedFrom(before.read.placedBy)
                val remade = before.read.madeFrom?.let { made.changedFrom(it) }
                if (moved != null && remade != null) {
                    return before.again(document, madeOf, bodiesOf, now, moved + remade + now.reordered)
                }
            }
            val placed = LinkedHashMap<PartId, Placed>(document.parts.size * 2)
            val changed = ArrayList<PartId>()
            document.parts.forEach { part ->
                val made = madeOf(part.id)
                val at = placements[part.id] ?: Transform.IDENTITY
                val was = before?.placed?.get(part.id)
                if (was != null && was.standsAs(made, at)) {
                    placed[part.id] = was
                } else {
                    val bodies = bodiesOf(part.id)
                    if (bodies.isNotEmpty()) {
                        placed[part.id] = Placed(made, at, bodies)
                    }
                    changed += part.id
                }
            }
            if (before == null) {
                val partners = allPartners(placed)
                val space = PartSpace.of(placed.map { (id, at) -> PartSpace.Entry(id, at, at.box) })
                val ordered = PartPairs.of(now.order, partners)
                return PartBoxes(placed, now, space, partners, ordered).also {
                    it.partsHeld = placed.size
                    it.pairsEdited = ordered.size
                }
            }
            val gone = before.placed.keys.filterNotTo(LinkedHashSet()) { it in placed }
            return again(placed, before, changed, gone, now)
        }

        /**
         * [of] where [before] was found for the parts as [made] was before an edit of some parts alone, the parts
         * [changed] made anew, placed elsewhere, added or taken away: only those are boxed and held against the others,
         * whose boxes are carried on, and nothing is looked up for any other part (change isolation).
         */
        private fun PartBoxes.again(
            document: Document,
            madeOf: (PartId) -> Any,
            bodiesOf: (PartId) -> Collection<Volume>,
            now: Read,
            changed: Set<PartId>,
        ): PartBoxes {
            val before = this
            val placements = now.placedBy
            val changes = LinkedHashMap<PartId, Placed?>()
            val anew = ArrayList<PartId>()
            for (id in changed) {
                val was = before.placed[id]
                val now = if (id in document.partsById) madeOf(id) else null
                val at = placements[id] ?: Transform.IDENTITY
                if (was != null && now != null && was.standsAs(now, at)) continue
                val bodies = if (now == null) emptyList() else bodiesOf(id)
                changes[id] = if (now == null || bodies.isEmpty()) {
                    null
                } else {
                    Placed(now, at, bodies)
                }
                anew += id
            }
            val placed = before.placed.edited(changes)
            val gone = changes.keys.filterTo(LinkedHashSet()) { it !in placed && it in before.placed }
            return again(placed, before, anew, gone, now)
        }

        // Sweep by lowest x, comparing only parts that may meet along x.
        private fun allPartners(placed: Map<PartId, Placed>): Map<PartId, Set<PartId>> {
            val sorted = placed.entries.sortedBy { it.value.box.minX }
            val partners = LinkedHashMap<PartId, MutableSet<PartId>>()
            sorted.forEachIndexed { i, (a, one) ->
                for (j in i + 1 until sorted.size) {
                    val (b, other) = sorted[j]
                    if (other.box.minX > one.box.maxX) break
                    if (one.box.overlaps(other.box)) {
                        partners.getOrPut(a, ::LinkedHashSet) += b
                        partners.getOrPut(b, ::LinkedHashSet) += a
                    }
                }
            }
            return partners
        }

        /**
         * [before]'s boxes and pairs with the parts [changed] made anew or moved, and those [gone], put in and taken out:
         * each changed part's old pairs are taken from its partners alone, its box put in the kept space, and the parts it
         * meets found down that space, so an edit's work grows with the parts it changed and the parts they meet, never
         * with the document's.
         */
        private fun again(placed: Map<PartId, Placed>, before: PartBoxes, changed: List<PartId>, gone: Set<PartId>, now: Read): PartBoxes {
            val edits = Partnering(before.partners)
            val touched = changed.toSet() + gone
            touched.forEach(edits::takeOut)
            val live = { id: PartId, version: Any -> placed[id] === version }
            val entries = changed.mapNotNull { id -> placed[id]?.let { PartSpace.Entry(id, it, it.box) } }
            val space = before.space.with(entries, placed.size, live)
            val met = entries.sumOf { entry ->
                space.overlapping(entry.box, live) { other ->
                    if (other != entry.part && entry.box.overlaps(placed.getValue(other).box)) edits.pair(entry.part, other)
                }
            }
            val partners = if (touched.isEmpty()) before.partners else edits.partners()
            val affectedPairs = now.reordered?.let {
                val affected = touched + it
                ChangedPairs(pairsAt(affected, before.read.order, before.partners), pairsAt(affected, now.order, partners))
            }
            val changes = affectedPairs?.let { pairs ->
                val removed = pairs.previous.filter { (key, pair) -> pairs.current[key] != pair }.keys
                val added = pairs.current.filter { (key, pair) -> pairs.previous[key] != pair }
                before.ordered.edited(removed, added) to (removed.size + added.size)
            }
            val ordered = changes?.first ?: PartPairs.of(now.order, partners)
            return PartBoxes(placed, now, space, partners, ordered, affectedPairs).also {
                it.partsHeld = entries.size
                it.boxesMet = met
                it.pairsEdited = changes?.second ?: ordered.size
            }
        }

        private fun pairsAt(
            affected: Set<PartId>,
            order: Map<PartId, Int>,
            partners: Map<PartId, Set<PartId>>,
        ): Map<Long, Pair<PartId, PartId>> = buildMap {
            for (a in affected) {
                val first = order[a] ?: continue
                for (b in partners[a].orEmpty()) {
                    val second = order.getValue(b)
                    if (first < second) put(PartPairs.key(first, second), a to b)
                    if (second < first && b !in affected) put(PartPairs.key(second, first), b to a)
                }
            }
        }

        /** Parts' partners as [before] had them, edited: only the parts an edit names are copied. */
        private class Partnering(private val before: Map<PartId, Set<PartId>>) {
            private val edits = LinkedHashMap<PartId, MutableSet<PartId>?>()

            // The partners of [id] to change: [before]'s, copied when first changed.
            private fun of(id: PartId): MutableSet<PartId> =
                edits[id] ?: LinkedHashSet(if (id in edits) emptySet() else before[id].orEmpty()).also { edits[id] = it }

            /** Takes [id]'s pairs out, from its partners' sides too. */
            fun takeOut(id: PartId) {
                (if (id in edits) edits[id].orEmpty().toList() else before[id].orEmpty()).forEach { other -> of(other).remove(id) }
                edits[id] = null
            }

            /** Puts the pair of [one] and [other] in. */
            fun pair(one: PartId, other: PartId) {
                of(one) += other
                of(other) += one
            }

            fun partners(): Map<PartId, Set<PartId>> = before.edited(edits.mapValues { (_, it) -> it?.takeIf(Set<PartId>::isNotEmpty) })
        }
    }
}
