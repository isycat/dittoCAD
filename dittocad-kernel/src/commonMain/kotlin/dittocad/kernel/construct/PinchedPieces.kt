package dittocad.kernel.construct

import dittocad.kernel.boolean.coincident
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.facesCalledAny
import dittocad.kernel.topology.over

/** Candidate faces inspected when finding pinched pieces of a fillet chain: work, counted and never timed. */
internal object PinchedWork {
    var candidatesChecked = 0L
}

/** Pieces of a fillet a face cutting it parted from the rest at a point. */
internal object PinchedPieces {
    /**
     * The pieces of the fillets of [rounds] that a face cutting them pinched off at a point, as a hole whose wall touches
     * the wall a fillet rounds crosses its rail there: on a fillet's own surface, meeting it only at a corner, and running
     * along a face it rounds, no round of their own with only that rail left. They are the fillet's, and come off with it.
     * A face on the fillet's surface that meets it along an edge, or runs along none of its faces, as a groove going on
     * from it, is no such piece.
     */
    fun of(body: Body, rounds: List<Round>, tolerance: Tolerance): Set<FaceName> {
        val worked = tolerance.over(body)
        val closing = rounds.flatMapTo(LinkedHashSet()) { it.chain + it.face }
        val sides = rounds.flatMapTo(LinkedHashSet()) { it.sides.first + it.sides.second }
        val chain = body.facesCalledAny(closing)
        val corners = chain.flatMapTo(LinkedHashSet()) { face -> face.edges.flatMap { listOf(it.startVertex, it.endVertex) } }
        val chainEdges = chain.flatMapTo(LinkedHashSet()) { it.edges }
        val sideEdges = body.facesCalledAny(sides).flatMapTo(LinkedHashSet()) { it.edges }
        val candidates = sideEdges.flatMapTo(LinkedHashSet()) { body.facesOn(it) }.sortedWith(body.inBodyOrder)
        return candidates.filter { piece ->
            PinchedWork.candidatesChecked++
            piece.name !in closing && piece.edges.none(chainEdges::contains) &&
                piece.edges.any { it.startVertex in corners || it.endVertex in corners } &&
                chain.any { coincident(it, piece, worked) }
        }.mapTo(LinkedHashSet()) { it.name }
    }
}
