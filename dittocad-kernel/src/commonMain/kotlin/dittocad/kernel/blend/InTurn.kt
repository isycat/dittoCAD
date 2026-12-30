package dittocad.kernel.blend

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge

/**
 * Blends of both kinds meeting at corners the sweep does not build, made in turn: the edges of one kind first, then
 * those of the other, each carried on round the first blends where its outline now runs over them, as a convex fillet
 * rolls on round a concave one at a pocket's rim. The concave ones go first, the material they add being what the
 * convex ones then round; where that cannot be made, or leaves the convex ones to run out part of the way along a smooth
 * outline where the other order would leave none to, the convex ones; and where neither can, the second kind's edges
 * as the first blends leave them, carried on round nothing. Null where the edges are of one kind, or the two kinds meet
 * at no vertex.
 */
internal class InTurn(
    private val body: Body,
    private val edges: List<Edge>,
    private val tolerance: Tolerance,
    private val blend: (Body, List<Edge>) -> Body,
) {
    fun result(): Body? {
        if (edges.any { body.facesOn(it).size != 2 }) return null
        val (convex, concave) = edges.partition { convex(it, body) }
        val meet = convex.flatMap(::ends).toSet().intersect(concave.flatMap(::ends).toSet())
        if (convex.isEmpty() || concave.isEmpty() || meet.isEmpty()) return null
        val orders = listOf(concave to convex, convex to concave)
        // Where neither order carries the second kind on round the first, its own pieces are blended as they are left:
        // each ends where the first blends cut its edge short, as it would for one who made the two in two steps.
        val once = orders.mapNotNull { (first, then) -> outcomeOf { Once(blend(body, first), then) }.orNull() }
        val ordered = once.sortedBy { if (it.runsOut) 1 else 0 }
        return listOf(true, false).firstNotNullOfOrNull { round ->
            ordered.firstNotNullOfOrNull { outcomeOf { it.carried(round) }.orNull() }
        }
    }

    private fun ends(edge: Edge) = listOf(edge.startVertex, edge.endVertex)

    /** The body [once] its first kind of edges is blended, [then] the other kind's to blend on it. */
    private inner class Once(private val once: Body, private val then: List<Edge>) {
        /** Each edge's pieces left there. */
        private val pieces = then.flatMap { edge ->
            val faces = body.facesOn(edge)
            Blends.edgesBetween(once, faces[0].name, faces[1].name).filter { piece -> edge.distanceTo(piece.midpoint) <= tolerance.linear }
        }

        /** The pieces, and the edges their outline runs on into from them round the first blends. */
        private val chained = tangentChains(once, pieces) { edge -> once.facesOn(edge).any { body.faceNamed(it.name) == null } }

        /**
         * Whether the outline runs on smoothly past where the first blends end, into an edge of the same kind not picked:
         * the second blends would then run out along it.
         */
        val runsOut: Boolean = convex(then.first(), body).let { kind ->
            val onward = tangentChains(once, pieces) { edge -> once.facesOn(edge).size == 2 && convex(edge, once) == kind }
            val chainedSet = chained.toSet()
            onward.any { it !in chainedSet }
        }

        /** [then] blended on [once]: each edge's pieces left there, and, [round] the first blends, the edges carried on into. */
        fun carried(round: Boolean): Body = blend(once, if (round) chained else pieces)
    }

    /** Whether the faces beside [edge] in [on] meet in a convex crease. */
    private fun convex(edge: Edge, on: Body): Boolean = convexAlong(edge, on.facesOn(edge))
}
