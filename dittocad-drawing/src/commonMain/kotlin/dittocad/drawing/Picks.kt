package dittocad.drawing

import dittocad.kernel.blend.Blends
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeAnchor
import dittocad.model.document.EdgePoint
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.model.document.UsedEdge
import kotlin.math.abs

/** A point of the part a dimension can measure from, [at] in the view, and how a dimension names it. */
data class PickedCorner(val at: Vec2, val anchor: EdgeAnchor)

/** A straight edge seen in the view from [from] to [to], its ends as the edge has them, first and last. */
data class PickedStraight(val from: Vec2, val to: Vec2, val edge: UsedEdge)

/** A round edge seen round in the view, about [centre] of [radius], [whole] where it is a full circle. */
data class PickedRound(val centre: Vec2, val radius: Double, val whole: Boolean, val edge: UsedEdge)

/**
 * What a dimension can be put on in a view, in millimetres of the part across and up from its middle: each edge's ends
 * and middle and each round edge's centre, each straight edge seen as more than a point, and each round edge seen
 * round. Every one is named as dimensions name edges, so a dimension put on it follows the part.
 */
class ViewPicks(val corners: List<PickedCorner>, val straights: List<PickedStraight>, val rounds: List<PickedRound>) {
    /** These picks within [radius] of [centre], moved so [centre] is their origin, as a detail sees them. */
    fun within(centre: Vec2, radius: Double): ViewPicks = ViewPicks(
        corners.filter { it.at.distanceTo(centre) <= radius }.map { it.copy(at = it.at - centre) },
        straights.filter { it.from.distanceTo(centre) <= radius && it.to.distanceTo(centre) <= radius }
            .map { it.copy(from = it.from - centre, to = it.to - centre) },
        rounds.filter { it.centre.distanceTo(centre) + it.radius <= radius }.map { it.copy(centre = it.centre - centre) },
    )

    companion object {
        val NONE = ViewPicks(emptyList(), emptyList(), emptyList())

        /** What can be picked of [bodies] seen in [frame] about [middle]. */
        fun of(bodies: Map<BodyId, Body>, frame: ViewFrame, middle: Vec3): ViewPicks {
            val edges = bodies.flatMap { (id, body) -> named(id, body) }
            fun seen(point: Vec3) = frame.seen(point, middle)
            val corners = edges.flatMap { (used, edge) ->
                val ends = listOf(edge.startVertex.position, edge.endVertex.position).sortedWith(compareBy({ it.x }, { it.y }, { it.z }))
                listOf(
                    PickedCorner(seen(ends.first()), EdgeAnchor(used, EdgePoint.FIRST)),
                    PickedCorner(seen(ends.last()), EdgeAnchor(used, EdgePoint.LAST)),
                    PickedCorner(seen(edge.midpoint), EdgeAnchor(used, EdgePoint.MIDDLE)),
                ) + listOfNotNull((edge.curve as? Circle)?.let { PickedCorner(seen(it.frame.origin), EdgeAnchor(used, EdgePoint.CENTRE)) })
            }
            val straights = edges.filter { it.second.curve is Line }.map { (used, edge) ->
                val ends = listOf(edge.startVertex.position, edge.endVertex.position).sortedWith(compareBy({ it.x }, { it.y }, { it.z }))
                PickedStraight(seen(ends.first()), seen(ends.last()), used)
            }.filter { it.from.distanceTo(it.to) > SEEN_END_ON }
            val rounds = edges.mapNotNull { (used, edge) ->
                val circle = edge.curve as? Circle ?: return@mapNotNull null
                if (abs(abs(circle.frame.z dot frame.toward) - 1.0) > SQUARE) return@mapNotNull null
                PickedRound(seen(circle.frame.origin), circle.radius, edge.isClosed, used)
            }
            return ViewPicks(corners, straights, rounds)
        }

        /** Each edge of [body] between two faces, named by their names in name order and, where they share several, its place among them. */
        private fun named(id: BodyId, body: Body) = body.faces.flatMap { face -> face.edges.map { it to face } }
            .groupBy({ it.first }, { it.second })
            .mapNotNull { (edge, faces) ->
                val (first, second) = faces.map { it.name.value }.sorted().takeIf { it.size == 2 } ?: return@mapNotNull null
                val pieces = Blends.edgesBetween(body, FaceName(first), FaceName(second))
                    .sortedWith(compareBy({ it.midpoint.x }, { it.midpoint.y }, { it.midpoint.z }))
                UsedEdge(id, EdgeReference(FaceReference(first), FaceReference(second)), pieces.indexOf(edge).coerceAtLeast(0)) to edge
            }

        private const val SEEN_END_ON = 1e-9
        private const val SQUARE = 1e-9
    }
}
