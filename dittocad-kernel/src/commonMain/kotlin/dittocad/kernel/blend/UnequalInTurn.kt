package dittocad.kernel.blend

import dittocad.kernel.diagnostics.FailureKind
import dittocad.kernel.diagnostics.fail
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex

/**
 * Fillets of [radii] where balls of different sizes meet at an outside or inside corner of three or more: made in turn, the largest first,
 * each smaller one carried on round the larger where its outline now runs over it. Each face there is then where a ball
 * of its fillet's own radius rolled, so an outside corner only loses material and bends one way all over. Three sizes at
 * one corner are refused: the ball rolling round the largest would have to change its size on the way.
 */
internal class UnequalInTurn(
    private val body: Body,
    private val radii: Map<Edge, Double>,
    private val tolerance: Tolerance,
    private val fillet: (Body, List<Edge>, Double) -> Body,
) {
    /** The corners where three or more of the edges end, all turning out or all in, their radii not all one. */
    private val corners: Map<Vertex, List<Edge>> = radii.keys
        .flatMap { edge -> listOf(edge.startVertex to edge, edge.endVertex to edge) }
        .groupBy({ it.first }, { it.second })
        .filterValues { edges -> edges.size > 2 && sizesOf(edges).size > 1 && edges.map(body::turnsOut).distinct().size == 1 }

    private fun sizesOf(edges: List<Edge>) = edges.map(radii::getValue).distinct()

    /** The body with the fillets made; null where no such corner is among theirs. */
    fun result(): Body? {
        if (corners.isEmpty()) return null
        corners.entries.firstOrNull { (_, edges) -> sizesOf(edges).size > 2 }?.let { (at, edges) ->
            unequal(at, edges.flatMap(body::facesOn).map(Face::name).distinct())
        }
        val own = body.faces.mapTo(LinkedHashSet(), Face::name)
        val sizes = radii.entries.groupBy({ it.value }, { it.key }).entries.sortedByDescending { it.key }
        return sizes.fold(body) { made, (radius, edges) -> fillet(made, edges.flatMap { left(made, it) }.carriedRound(made, own), radius) }
    }

    /** What the fillets made so far leave of [edge] in [made]. */
    private fun left(made: Body, edge: Edge): List<Edge> {
        val (one, other) = body.facesOn(edge).map(Face::name)
        return Blends.edgesBetween(made, one, other).filter { edge.distanceTo(it.midpoint) <= tolerance.linear }
    }

    /** These edges of [made] and those they run on into round its fillets, whose faces are not among the body's [own]. */
    private fun List<Edge>.carriedRound(made: Body, own: Set<FaceName>): List<Edge> =
        tangentChains(made, this) { edge -> made.facesOn(edge).any { it.name !in own } }
}

/** Refuses the corner at [vertex], between [faces]: fillets of different radii meet there that no order makes. */
internal fun unequal(vertex: Vertex, faces: List<FaceName>): Nothing = fail(
    FailureKind.UNSUPPORTED_GEOMETRY,
    "fillets of different radii meeting at a corner are not built yet",
    listOf(vertex.position),
    faces,
)
