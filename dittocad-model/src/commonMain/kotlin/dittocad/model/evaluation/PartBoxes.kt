package dittocad.model.evaluation

import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.topology.Body
import dittocad.model.document.Document
import dittocad.model.document.PartId

/**
 * Each part's box where it stands, and the pairs of parts whose boxes meet: the only pairs that may clash. Found again
 * for an edit only where the edit reached (change isolation): a part made as it was, standing where it stood, keeps its
 * box and every pair it was in, and only a part made anew or moved is held against the others' boxes.
 */
class PartBoxes private constructor(
    private val placed: Map<PartId, Placed>,
    // The parts' boxes kept across edits, and each part's partners: the parts whose boxes meet its.
    private val space: PartSpace,
    private val partners: Map<PartId, Set<PartId>>,
    // The pairs in the document's order where already known, as a sweep of every part finds them.
    private val known: List<Pair<PartId, PartId>>?,
    // What the parts were made as and placed by: a later edit of the one says which parts it changed ([EditedMap]).
    private val madeFrom: Map<PartId, *>?,
    private val placedBy: Map<PartId, Transform>,
) {
    /** The pairs of parts whose boxes meet, in the document's order: by their first parts' places, then their second's. */
    val pairs: List<Pair<PartId, PartId>> by lazy {
        known ?: partners.flatMap { (a, others) ->
            val one = placed.getValue(a)
            others.mapNotNull { b -> placed.getValue(b).takeIf { it.index > one.index }?.let { key(one, it) } }
        }.sorted().map { byIndex(it) }
    }

    // The parts by their places in the document, read only to list the pairs.
    private val byPlace: Map<Int, PartId> by lazy { placed.entries.associate { (id, at) -> at.index to id } }

    private fun byIndex(key: Long): Pair<PartId, PartId> =
        byPlace.getValue((key shr Int.SIZE_BITS).toInt()) to byPlace.getValue((key and LOW).toInt())

    /**
     * A part's box [box] where [at] places it, as it was [made] (each evaluation the same object while the part is
     * unchanged), and its [index] among the document's parts, which orders each pair it is in.
     */
    private class Placed(val made: Any, val at: Transform, val box: Aabb, val index: Int) {
        /** Whether this is the part made as [made], standing at [at], [index]-th in the document. */
        fun standsAs(made: Any, at: Transform, index: Int) = this.made === made && this.at == at && this.index == index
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
         * anew nor moved since are [before]'s. Where the parts are made as [made] says, an edit ([EditedMap]) of what
         * [before]'s were made as, placed by the same [placements], only the parts it changed are looked at ([again]).
         */
        fun of(
            document: Document,
            madeOf: (PartId) -> Any,
            bodiesOf: (PartId) -> Collection<Body>,
            placements: Map<PartId, Transform>,
            before: PartBoxes? = null,
            made: Map<PartId, *>? = null,
        ): PartBoxes {
            val edited = (made as? EditedMap<PartId, *>)?.takeIf {
                before?.placedBy === placements &&
                    it.changedSince(before?.madeFrom) != null
            }
            if (before != null && edited != null) return again(document, madeOf, bodiesOf, before, edited)
            val placed = HashMap<PartId, Placed>(document.parts.size * 2)
            val changed = ArrayList<PartId>()
            document.parts.forEachIndexed { index, part ->
                val made = madeOf(part.id)
                val at = placements[part.id] ?: Transform.IDENTITY
                val was = before?.placed?.get(part.id)
                if (was != null && was.standsAs(made, at, index)) {
                    placed[part.id] = was
                } else {
                    val bodies = bodiesOf(part.id)
                    if (bodies.isNotEmpty()) {
                        placed[part.id] =
                            Placed(made, at, bodies.map { Interference.placedBox(it.bounds, at) }.reduce(Aabb::union), index)
                    }
                    changed += part.id
                }
            }
            if (before == null) {
                val pairs = allPairs(placed)
                val partners = HashMap<PartId, MutableSet<PartId>>()
                pairs.forEach { (a, b) ->
                    partners.getOrPut(a, ::LinkedHashSet) += b
                    partners.getOrPut(b, ::LinkedHashSet) += a
                }
                val space = PartSpace.of(placed.map { (id, at) -> PartSpace.Entry(id, at, at.box) })
                return PartBoxes(placed, space, partners, pairs, made, placements).also { it.partsHeld = placed.size }
            }
            val gone = before.placed.keys.filterNotTo(HashSet()) { it in placed }
            return again(placed, before, changed, gone).boxes(placed, made, placements)
        }

        /**
         * [of] where [before] was found for the parts as [made] was before an edit of some parts alone, placed
         * as they were: only those are boxed and held against the others, whose boxes are carried on, and nothing is
         * looked up for any other part (change isolation).
         */
        private fun again(
            document: Document,
            madeOf: (PartId) -> Any,
            bodiesOf: (PartId) -> Collection<Body>,
            before: PartBoxes,
            made: EditedMap<PartId, *>,
        ): PartBoxes {
            val placements = before.placedBy
            val changed = made.changedSince(before.madeFrom).orEmpty()
            val changes = HashMap<PartId, Placed?>()
            val anew = ArrayList<PartId>()
            for (id in changed) {
                val index = document.partPlaces[id] ?: -1
                val was = before.placed[id]
                val now = madeOf(id)
                val at = placements[id] ?: Transform.IDENTITY
                if (was != null && was.standsAs(now, at, index)) continue
                val bodies = if (index < 0) emptyList() else bodiesOf(id)
                changes[id] =
                    if (bodies.isEmpty()) {
                        null
                    } else {
                        Placed(
                            now,
                            at,
                            bodies.map {
                                Interference.placedBox(it.bounds, at)
                            }.reduce(Aabb::union),
                            index,
                        )
                    }
                anew += id
            }
            val placed = before.placed.edited(changes)
            val gone = changes.keys.filterTo(HashSet()) { it !in placed && it in before.placed }
            return again(placed, before, anew, gone).boxes(placed, made, placements)
        }

        // Every pair whose boxes meet, in the document's order, the boxes swept along x in order of their lowest x: each
        // held only against those it may reach along x, never against every other part.
        private fun allPairs(placed: Map<PartId, Placed>): List<Pair<PartId, PartId>> {
            val sorted = placed.entries.sortedBy { it.value.box.min.x }
            val pairs = ArrayList<Pair<PartId, PartId>>()
            sorted.forEachIndexed { i, (a, one) ->
                for (j in i + 1 until sorted.size) {
                    val (b, other) = sorted[j]
                    if (other.box.min.x > one.box.max.x) break
                    if (one.box.overlaps(other.box)) pairs += ordered(a, one, b, other)
                }
            }
            return inOrder(pairs, placed)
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
            fun boxes(placed: Map<PartId, Placed>, made: Map<PartId, *>?, placements: Map<PartId, Transform>) =
                PartBoxes(placed, space, partners, known, made, placements).also {
                    it.partsHeld = held
                    it.boxesMet = met
                }
        }

        /** Parts' partners as [before] had them, edited: only the parts an edit names are copied. */
        private class Partnering(private val before: Map<PartId, Set<PartId>>) {
            private val edits = HashMap<PartId, MutableSet<PartId>?>()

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

        // [pairs] in the document's order: by their first parts' places among its parts, then their second's.
        private fun inOrder(pairs: List<Pair<PartId, PartId>>, placed: Map<PartId, Placed>) =
            pairs.sortedWith(compareBy({ placed.getValue(it.first).index }, { placed.getValue(it.second).index }))

        // A pair's two places in the document, the lower first, as one number that sorts as the pair does.
        private fun key(one: Placed, other: Placed): Long = (one.index.toLong() shl Int.SIZE_BITS) or other.index.toLong()

        private const val LOW = 0xFFFFFFFFL

        // The two parts in the order the document lists them.
        private fun ordered(a: PartId, one: Placed, b: PartId, other: Placed) = if (one.index < other.index) a to b else b to a
    }
}
