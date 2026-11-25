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
class PartBoxes private constructor(private val placed: Map<PartId, Placed>, val pairs: List<Pair<PartId, PartId>>) {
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

    companion object {
        /**
         * [document]'s parts placed as [placements] says, each made as [madeOf] says with the bodies [bodiesOf] gives
         * it, and the pairs whose boxes meet, from what [before] found where it can: the pairs of parts neither made
         * anew nor moved since are [before]'s.
         */
        fun of(
            document: Document,
            madeOf: (PartId) -> Any,
            bodiesOf: (PartId) -> Collection<Body>,
            placements: Map<PartId, Transform>,
            before: PartBoxes? = null,
        ): PartBoxes {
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
            val gone = before?.placed?.keys.orEmpty().filterNotTo(HashSet()) { it in placed }
            // Where most parts changed, sweeping them all does less than holding each changed one against every other.
            val swept = before == null || changed.size * SWEEP_SHARE > placed.size
            val pairs = if (swept) allPairs(placed) else pairsAgain(placed, checkNotNull(before), changed, gone)
            return PartBoxes(placed, pairs).also { it.partsHeld = if (swept) placed.size else changed.count { id -> id in placed } }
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
            return pairs.sortedWith(compareBy({ placed.getValue(it.first).index }, { placed.getValue(it.second).index }))
        }

        // [before]'s pairs of parts unchanged and still there, and each changed part's pairs with every part there.
        private fun pairsAgain(
            placed: Map<PartId, Placed>,
            before: PartBoxes,
            changed: List<PartId>,
            gone: Set<PartId>,
        ): List<Pair<PartId, PartId>> {
            if (changed.isEmpty() && gone.isEmpty()) return before.pairs
            val turn = changed.withIndex().associate { (k, id) -> id to k }
            val pairs = before.pairs.filterTo(ArrayList()) { (a, b) -> a !in turn && b !in turn && a !in gone && b !in gone }
            changed.forEachIndexed { k, a ->
                val one = placed[a] ?: return@forEachIndexed
                placed.forEach { (b, other) ->
                    // A pair of two changed parts is found from the first of them alone.
                    val counted = b != a && (turn[b] ?: k) >= k
                    if (counted && one.box.overlaps(other.box)) pairs += ordered(a, one, b, other)
                }
            }
            return pairs
        }

        // The two parts in the order the document lists them.
        private fun ordered(a: PartId, one: Placed, b: PartId, other: Placed) = if (one.index < other.index) a to b else b to a

        // One part changed in this many or more, and each changed one is held against every other.
        private const val SWEEP_SHARE = 8
    }
}
