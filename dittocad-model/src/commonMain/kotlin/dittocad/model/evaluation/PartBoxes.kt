package dittocad.model.evaluation

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.topology.Body
import dittocad.model.document.Document
import dittocad.model.document.PartId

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
    // The pairs in the document's order where already known, as a sweep of every part finds them.
    private val known: List<Pair<PartId, PartId>>?,
) {
    /**
     * What the boxes were found from: each part's place among the document's parts, which orders the pairs (the
     * document's own map), and what the parts were made as and placed by, whose later edits say which parts changed
     * ([EditedMap]).
     */
    private class Read(val order: Map<PartId, Int>, val madeFrom: Map<PartId, *>?, val placedBy: Map<PartId, Transform>)

    private val order get() = read.order

    /** The pairs of parts whose boxes meet, in the document's order: by their first parts' places, then their second's. */
    val pairs: List<Pair<PartId, PartId>> by lazy {
        known ?: partners.flatMap { (a, others) ->
            val one = order[a] ?: return@flatMap emptyList()
            others.mapNotNull { b -> order[b]?.takeIf { it > one }?.let { key(one, it) to (a to b) } }
        }.sortedBy { it.first }.map { it.second }
    }

    /** A part's box [box] where [at] places it, as it was [made] (each evaluation the same object while the part is unchanged). */
    private class Placed(val made: Any, val at: Transform, val box: Aabb) {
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
            if (before != null && made != null) {
                val moved = placements.changedFrom(before.read.placedBy)
                val remade = before.read.madeFrom?.let { made.changedFrom(it) }
                if (moved != null && remade != null) {
                    return before.again(document, madeOf, bodiesOf, Read(document.partPlaces, made, placements), moved + remade)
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
                        placed[part.id] = Placed(made, at, bodies.map { Interference.placedBox(it.placedBounds(), at) }.reduce(Aabb::union))
                    }
                    changed += part.id
                }
            }
            val order = document.partPlaces
            if (before == null) {
                val pairs = allPairs(placed, order)
                val partners = LinkedHashMap<PartId, MutableSet<PartId>>()
                pairs.forEach { (a, b) ->
                    partners.getOrPut(a, ::LinkedHashSet) += b
                    partners.getOrPut(b, ::LinkedHashSet) += a
                }
                val space = PartSpace.of(placed.map { (id, at) -> PartSpace.Entry(id, at, at.box) })
                return PartBoxes(placed, Read(order, made, placements), space, partners, pairs).also { it.partsHeld = placed.size }
            }
            val gone = before.placed.keys.filterNotTo(LinkedHashSet()) { it in placed }
            return again(placed, before, changed, gone).boxes(placed, Read(order, made, placements))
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
                    Placed(now, at, bodies.map { Interference.placedBox(it.placedBounds(), at) }.reduce(Aabb::union))
                }
                anew += id
            }
            val placed = before.placed.edited(changes)
            val gone = changes.keys.filterTo(LinkedHashSet()) { it !in placed && it in before.placed }
            return again(placed, before, anew, gone).boxes(placed, now)
        }

        // Every pair whose boxes meet, in the document's order, the boxes swept along x in order of their lowest x: each
        // held only against those it may reach along x, never against every other part.
        private fun allPairs(placed: Map<PartId, Placed>, order: Map<PartId, Int>): List<Pair<PartId, PartId>> {
            val sorted = placed.entries.sortedBy { it.value.box.minX }
            val pairs = ArrayList<Pair<PartId, PartId>>()
            sorted.forEachIndexed { i, (a, one) ->
                for (j in i + 1 until sorted.size) {
                    val (b, other) = sorted[j]
                    if (other.box.minX > one.box.maxX) break
                    if (one.box.overlaps(other.box)) pairs += if (order.getValue(a) < order.getValue(b)) a to b else b to a
                }
            }
            return pairs.sortedWith(compareBy({ order.getValue(it.first) }, { order.getValue(it.second) }))
        }

        /**
         * [before]'s boxes and pairs with the parts [changed] made anew or moved, and those [gone], put in and taken out:
         * each changed part's old pairs are taken from its partners alone, its box put in the kept space, and the parts it
         * meets found down that space, so an edit's work grows with the parts it changed and the parts they meet, never
         * with the document's.
         */
        private fun again(placed: Map<PartId, Placed>, before: PartBoxes, changed: List<PartId>, gone: Set<PartId>): Kept {
            if (changed.isEmpty() && gone.isEmpty()) return Kept(before.space, before.partners, before.known, 0, 0)
            val edits = Partnering(before.partners)
            (changed + gone).forEach(edits::takeOut)
            val live = { id: PartId, version: Any -> placed[id] === version }
            val entries = changed.mapNotNull { id -> placed[id]?.let { PartSpace.Entry(id, it, it.box) } }
            val space = before.space.with(entries, placed.size, live)
            val met = entries.sumOf { entry ->
                space.overlapping(entry.box, live) { other ->
                    if (other != entry.part && entry.box.overlaps(placed.getValue(other).box)) edits.pair(entry.part, other)
                }
            }
            return Kept(space, edits.partners(), null, entries.size, met)
        }

        /** What [again] keeps: the parts' boxes, their partners and their pairs where known, and the work it took. */
        private class Kept(
            val space: PartSpace,
            val partners: Map<PartId, Set<PartId>>,
            val known: List<Pair<PartId, PartId>>?,
            val held: Int,
            val met: Int,
        ) {
            fun boxes(placed: Map<PartId, Placed>, read: Read) = PartBoxes(placed, read, space, partners, known).also {
                it.partsHeld = held
                it.boxesMet = met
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

        // A pair's two places in the document, the lower first, as one number that sorts as the pair does.
        private fun key(one: Int, other: Int): Long = (one.toLong() shl Int.SIZE_BITS) or other.toLong()
    }
}
