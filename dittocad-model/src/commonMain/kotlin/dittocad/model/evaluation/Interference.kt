package dittocad.model.evaluation

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.mesh.BodyMesh
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.transformed
import dittocad.model.document.Document
import dittocad.model.document.PartId
import dittocad.numbers.Order
import dittocad.numbers.Real

/**
 * Parts [a] and [b] taking up the same space, [volume] cubic millimetres of it, where [overlap] is, in the document, its
 * thickest piece [thickness] millimetres thick on average.
 */
data class Clash(val a: PartId, val b: PartId, val volume: Double, val overlap: List<Body>, val thickness: Double = 0.0)

/** What asking whether two parts clash came to: never a guess where they were not compared to the end. */
sealed interface ClashAnswer {
    /**
     * Compared to the end: [clash] where the two take up the same space thicker than the document's overlap warning
     * threshold, null where they do not; where a screw of one is in a tapped hole of the other, each [threaded] band
     * where its thread engages, which is no clash; and where they overlap no thicker than the threshold, [thinner].
     */
    data class Compared(val clash: Clash?, val threaded: List<Body> = emptyList(), val thinner: Clash? = null) : ClashAnswer

    /** Not compared: whoever asked wanted the answer no more before it was had. */
    data object Dropped : ClashAnswer

    /** Not compared: the kernel could not intersect two of their bodies, as [failure] says. */
    data class Refused(val failure: Failure) : ClashAnswer
}

/** Where a document's parts, placed, take up the same space. */
object Interference {
    /**
     * Each two of [document]'s parts whose bodies, as [bodiesOf] gives them in each part's own coordinates, placed as
     * [placements] says, overlap thicker than [threshold] millimetres: at nothing, every overlap there is; faces that
     * only touch overlap by nothing. Bodies whose boxes do not meet are not compared; a pair the kernel cannot intersect
     * is left out here, and said by [Candidates.asked].
     */
    fun of(
        document: Document,
        bodiesOf: (PartId) -> Collection<Body>,
        placements: Map<PartId, Transform>,
        threshold: Real = Real.ZERO,
    ): List<Clash> = candidates(document, bodiesOf, placements, threshold = threshold).let { found ->
        found.pairs.mapNotNull { found.clashOf(it) }
    }

    /**
     * [document]'s parts placed as [placements] says, their bodies as [bodiesOf] gives them, and the pairs of them whose
     * boxes meet: the only pairs that may clash, each to be asked on its own ([Candidates.clashOf]), so a search of many
     * parts can be stopped or let other work go first between any two pairs.
     */
    fun candidates(
        document: Document,
        bodiesOf: (PartId) -> Collection<Body>,
        placements: Map<PartId, Transform>,
        meshOf: (PartId, Body) -> BodyMesh? = { _, _ -> null },
        threshold: Real = Real.ZERO,
        meshTolerance: Double = 0.0,
    ): Candidates {
        val own = document.parts.associate { part -> part.id to bodiesOf(part.id).toList() }
        val ids = document.parts.map { it.id }.filter { own.getValue(it).isNotEmpty() }
        // Each part's box first, its bodies' own boxes (found once a body) carried where it stands: two parts whose boxes
        // do not meet are not looked into at all, and a part moved costs no body moved until a pair of it is asked.
        val boxes = ids.associateWith { id ->
            val at = placements[id] ?: Transform.IDENTITY
            own.getValue(id).map { body -> placedBox(body.bounds, at) }.reduce(Aabb::union)
        }
        val pairs = ids.flatMapIndexed { index, a ->
            ids.drop(index + 1).filter { b -> boxes.getValue(a).overlaps(boxes.getValue(b)) }.map { a to it }
        }
        return Candidates(own, placements, pairs, meshOf, threshold, meshTolerance)
    }

    /** [box] carried by [at]: the box round its eight corners moved, as large as the box it was or larger. */
    internal fun placedBox(box: Aabb, at: Transform): Aabb = if (at ==
        Transform.IDENTITY
    ) {
        box
    } else {
        box.corners.map(at::point).let { corners -> corners.drop(1).fold(Aabb(corners[0], corners[0]), Aabb::including) }
    }

    /**
     * Parts' bodies, each part's [own] placed as [placements] says when first asked, and the [pairs] of parts whose boxes
     * meet. Two bodies whose meshes, by [meshOf], hold no point of either inside the other deeper than [depth] only touch,
     * and are never intersected exactly ([MeshOverlap]); a body with no mesh is.
     */
    class Candidates internal constructor(
        private val own: Map<PartId, List<Body>>,
        private val placements: Map<PartId, Transform>,
        val pairs: List<Pair<PartId, PartId>>,
        private val meshOf: (PartId, Body) -> BodyMesh? = { _, _ -> null },
        private val threshold: Real = Real.ZERO,
        meshTolerance: Double = 0.0,
    ) {
        // How deep one mesh must lie in the other for the two to be intersected exactly: the threshold, less what the two
        // meshes may each be off their solids, so no overlap thicker than the threshold is ever passed over. Below
        // nothing, a point near the other mesh, within that much, is enough.
        private val depth = threshold.toDouble() - 2 * meshTolerance

        private val placed = HashMap<PartId, List<Pair<Body, Body>>>()

        /** How many pairs of bodies were intersected exactly so far: work, counted. */
        var exact: Int = 0
            private set

        /** How many pairs of bodies whose boxes meet their meshes found only touching, never intersected exactly. */
        var touching: Int = 0
            private set

        /** How many bodies were moved to where their parts stand so far: none until a pair is asked (work counted). */
        val bodiesPlaced: Int get() = placed.values.sumOf { it.size }

        // Each body as its part has it, and placed where the part stands.
        private fun placedOf(part: PartId): List<Pair<Body, Body>> = placed.getOrPut(part) {
            val at = placements[part] ?: Transform.IDENTITY
            own.getValue(part).map { it to if (at == Transform.IDENTITY) it else it.transformed(at) }
        }

        /** Whether [one] of part [a] and [other] of part [b], as each part has them, may take up the same space. */
        private fun mayMeet(a: PartId, one: Body, b: PartId, other: Body): Boolean {
            val first = meshPlaced(a, one) ?: return true
            val second = meshPlaced(b, other) ?: return true
            return MeshOverlap.mayOverlap(first, second, depth).also { if (!it) touching++ }
        }

        // Each body's mesh placed where its part stands, once however many pairs it is in.
        private val meshes = HashMap<Pair<PartId, Body>, MeshOverlap.Placed?>()

        private fun meshPlaced(part: PartId, body: Body): MeshOverlap.Placed? = meshes.getOrPut(part to body) {
            meshOf(part, body)?.let { MeshOverlap.Placed(it, placements[part] ?: Transform.IDENTITY) }
        }

        /** Where the two parts of [pair] take up the same space thicker than the threshold; null where they do not. */
        fun clashOf(pair: Pair<PartId, PartId>): Clash? = (asked(pair) as? ClashAnswer.Compared)?.clash

        /**
         * Whether the two parts of [pair] take up the same space by more than [least] cubic millimetres, for as long as
         * [going] says the answer is wanted, asked through the kernel's work: a pair dropped on the way, or one the
         * kernel cannot intersect, is said to be so, never taken for parts that are clear of each other.
         */
        fun asked(pair: Pair<PartId, PartId>, going: () -> Boolean = { true }): ClashAnswer {
            val (a, b) = pair
            val overlap = placedOf(a).flatMap { (ownOne, one) ->
                placedOf(b).filter { (ownOther, other) ->
                    other.bounds.overlaps(one.bounds) && mayMeet(a, ownOne, b, ownOther)
                }.mapNotNull { (_, other) ->
                    exact++
                    when (val met = Booleans.intersect(one, other, going = going) ?: return ClashAnswer.Dropped) {
                        is Outcome.Done -> met.value.takeIf { !it.isEmpty }
                        is Outcome.Failed -> return ClashAnswer.Refused(met.failure)
                    }
                }
            }
            // What is in both is an overlap however thin: no tolerance hides any (owner).
            // A screw's thread in its tapped hole, the band between the screw at its nominal size and the hole at the
            // thread's minor size, is no clash (owner report 572).
            val pieces = overlap.map { it to MassProperties.of(it) }.filter { (_, mass) -> mass.volume > 0.0 }
            val threads = ArrayList<Body>()
            // A piece that is a thread engaged and nothing more is no clash; one about a thread and more is what is left of
            // it without the band the thread engages in, if anything.
            val clashing = pieces.mapNotNull { (piece, mass) ->
                if (Threads.engaged(piece, mass)) return@mapNotNull null.also { threads += piece }
                val rest = Threads.withoutThread(piece) ?: return@mapNotNull piece to mass
                threads += piece
                rest.takeIf { !it.isEmpty }?.let { it to MassProperties.of(it) }?.takeIf { (_, left) -> left.volume > 0.0 }
            }
            // Thicker than the threshold, compared exactly with the threshold as written: a warning; else counted apart.
            val (above, below) = clashing.partition { (_, mass) -> Real.of(thickness(mass)).compare(threshold) == Order.Greater }
            return ClashAnswer.Compared(clashOf(a, b, above), threads, clashOf(a, b, below))
        }

        private fun clashOf(a: PartId, b: PartId, pieces: List<Pair<Body, MassProperties>>): Clash? = pieces.takeIf {
            it.isNotEmpty()
        }?.let {
            Clash(a, b, it.sumOf { (_, mass) -> mass.volume }, it.map { (piece, _) -> piece }, it.maxOf { (_, mass) -> thickness(mass) })
        }
    }

    /** How thick a piece is on average: its volume over half its area, a slab's own thickness. */
    private fun thickness(mass: MassProperties): Double = if (mass.area > 0.0) 2 * mass.volume / mass.area else 0.0
}
