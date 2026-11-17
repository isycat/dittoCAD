package dittocad.kernel.blend

import dittocad.kernel.diagnostics.outcomeOf
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face

/**
 * Blends of both kinds meeting at corners the sweep does not build, made in turn: the edges of one kind first, then
 * those of the other, each carried on round the first blends where its outline now runs over them, as a convex fillet
 * rolls on round a concave one at a pocket's rim. The concave ones go first, the material they add being what the
 * convex ones then round; where that cannot be made, the convex ones. Null where the edges are of one kind, or the two
 * kinds meet at no vertex.
 */
internal class InTurn(
    private val body: Body,
    private val edges: List<Edge>,
    private val tolerance: Tolerance,
    private val blend: (Body, List<Edge>) -> Body,
) {
    private val facesOf: Map<Edge, List<Face>> = body.faces.flatMap { face -> face.edges.map { it to face } }
        .groupBy({ it.first }, { it.second })

    fun result(): Body? {
        if (edges.any { facesOf[it]?.size != 2 }) return null
        val (convex, concave) = edges.partition(::convex)
        val meet = convex.flatMap(::ends).toSet().intersect(concave.flatMap(::ends).toSet())
        if (convex.isEmpty() || concave.isEmpty() || meet.isEmpty()) return null
        return listOf(concave to convex, convex to concave).firstNotNullOfOrNull { (first, then) ->
            outcomeOf { carried(blend(body, first), then) }.orNull()
        }
    }

    private fun ends(edge: Edge) = listOf(edge.startVertex, edge.endVertex)

    /** [then] blended on [once]: each edge's pieces left there, and the edges the first blends' outline runs on into from them. */
    private fun carried(once: Body, then: List<Edge>): Body {
        val names = body.faces.map(Face::name).toSet()
        val made = once.faces.filter { it.name !in names }.toSet()
        val onceFaces = once.faces.flatMap { face -> face.edges.map { it to face } }.groupBy({ it.first }, { it.second })
        val pieces = then.flatMap { edge ->
            val (a, b) = facesOf.getValue(edge).map(Face::name)
            Blends.edgesBetween(once, a, b).filter { piece -> edge.distanceTo(piece.midpoint) <= tolerance.linear }
        }
        val chained = tangentChains(once, pieces) { edge -> onceFaces[edge].orEmpty().any { it in made } }
        return blend(once, chained)
    }

    /** Whether the faces beside [edge] meet in a convex crease: the second turns away from the first's side of it. */
    private fun convex(edge: Edge): Boolean {
        val at = edge.midpoint
        val tangent = edge.curve.derivative((edge.start + edge.end) / 2)
        val (first, second) = facesOf.getValue(edge).let { faces ->
            val forward = faces.single { face -> face.loops.any { loop -> loop.coedges.any { it.edge === edge && it.forward } } }
            forward to faces.single { it !== forward }
        }
        return ((first.normalAt(at) cross tangent) dot second.normalAt(at)) < 0.0
    }
}
