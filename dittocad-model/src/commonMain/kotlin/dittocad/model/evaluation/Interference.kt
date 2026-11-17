package dittocad.model.evaluation

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.check.MassProperties
import dittocad.kernel.diagnostics.Failure
import dittocad.kernel.diagnostics.Outcome
import dittocad.kernel.math.Aabb
import dittocad.kernel.math.Transform
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.transformed
import dittocad.model.document.Document
import dittocad.model.document.PartId

/** Parts [a] and [b] taking up the same space, [volume] cubic millimetres of it, where [overlap] is, in the document. */
data class Clash(val a: PartId, val b: PartId, val volume: Double, val overlap: List<Body>)

/** What asking whether two parts clash came to: never a guess where they were not compared to the end. */
sealed interface ClashAnswer {
    /** Compared to the end: [clash] where the two take up the same space, null where they do not. */
    data class Compared(val clash: Clash?) : ClashAnswer

    /** Not compared: whoever asked wanted the answer no more before it was had. */
    data object Dropped : ClashAnswer

    /** Not compared: the kernel could not intersect two of their bodies, as [failure] says. */
    data class Refused(val failure: Failure) : ClashAnswer
}

/** Where a document's parts, placed, take up the same space. */
object Interference {
    /**
     * Each two of [document]'s parts whose bodies, as [bodiesOf] gives them in each part's own coordinates, placed as
     * [placements] says, overlap by more than [least] cubic millimetres: touching is no clash. Bodies whose boxes do not
     * meet are not compared; a pair the kernel cannot intersect is left out here, and said by [Candidates.asked].
     */
    fun of(
        document: Document,
        bodiesOf: (PartId) -> Collection<Body>,
        placements: Map<PartId, Transform>,
        least: Double = LEAST,
    ): List<Clash> = candidates(document, bodiesOf, placements).let { found -> found.pairs.mapNotNull { found.clashOf(it, least) } }

    /**
     * [document]'s parts placed as [placements] says, their bodies as [bodiesOf] gives them, and the pairs of them whose
     * boxes meet: the only pairs that may clash, each to be asked on its own ([Candidates.clashOf]), so a search of many
     * parts can be stopped or let other work go first between any two pairs.
     */
    fun candidates(document: Document, bodiesOf: (PartId) -> Collection<Body>, placements: Map<PartId, Transform>): Candidates {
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
        return Candidates(own, placements, pairs)
    }

    /** [box] carried by [at]: the box round its eight corners moved, as large as the box it was or larger. */
    internal fun placedBox(box: Aabb, at: Transform): Aabb = if (at ==
        Transform.IDENTITY
    ) {
        box
    } else {
        box.corners.map(at::point).let { corners -> corners.drop(1).fold(Aabb(corners[0], corners[0]), Aabb::including) }
    }

    /** Parts' bodies, each part's [own] placed as [placements] says when first asked, and the [pairs] of parts whose boxes meet. */
    class Candidates internal constructor(
        private val own: Map<PartId, List<Body>>,
        private val placements: Map<PartId, Transform>,
        val pairs: List<Pair<PartId, PartId>>,
    ) {
        private val placed = HashMap<PartId, List<Body>>()

        /** How many bodies were moved to where their parts stand so far: none until a pair is asked (work counted). */
        val bodiesPlaced: Int get() = placed.values.sumOf { it.size }

        private fun placedOf(part: PartId): List<Body> = placed.getOrPut(part) {
            val at = placements[part] ?: Transform.IDENTITY
            own.getValue(part).map { if (at == Transform.IDENTITY) it else it.transformed(at) }
        }

        /** Where the two parts of [pair] take up the same space by more than [least] cubic millimetres; null where they do not. */
        fun clashOf(pair: Pair<PartId, PartId>, least: Double = LEAST): Clash? = (asked(pair, least) as? ClashAnswer.Compared)?.clash

        /**
         * Whether the two parts of [pair] take up the same space by more than [least] cubic millimetres, for as long as
         * [going] says the answer is wanted, asked through the kernel's work: a pair dropped on the way, or one the
         * kernel cannot intersect, is said to be so, never taken for parts that are clear of each other.
         */
        fun asked(pair: Pair<PartId, PartId>, least: Double = LEAST, going: () -> Boolean = { true }): ClashAnswer {
            val (a, b) = pair
            val overlap = placedOf(a).flatMap { one ->
                placedOf(b).filter { it.bounds.overlaps(one.bounds) }.mapNotNull { other ->
                    when (val met = Booleans.intersect(one, other, going = going) ?: return ClashAnswer.Dropped) {
                        is Outcome.Done -> met.value.takeIf { !it.isEmpty }
                        is Outcome.Failed -> return ClashAnswer.Refused(met.failure)
                    }
                }
            }
            // A piece thinner than modelling precision is faces that touch, as a bearing seated in its bore whose sizes the
            // file gives a few microns apart: no clash.
            val thick = overlap.map { it to MassProperties.of(it) }.filter { (_, mass) -> thickness(mass) > THINNEST }
            val volume = thick.sumOf { it.second.volume }
            return ClashAnswer.Compared(Clash(a, b, volume, thick.map { it.first }).takeIf { volume > least })
        }
    }

    /** How thick a piece is on average: its volume over half its area, a slab's own thickness. */
    private fun thickness(mass: MassProperties): Double = if (mass.area > 0.0) 2 * mass.volume / mass.area else 0.0

    // Overlaps smaller than this, in cubic millimetres, are faces touching, not a clash.
    private const val LEAST = 1e-6

    // Pieces of overlap thinner than this, in millimetres, are faces touching within the precision files give sizes to.
    private const val THINNEST = 0.01
}
