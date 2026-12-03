package dittocad.drawing

import dittocad.kernel.blend.Blends
import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Curve
import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.FaceName
import dittocad.model.document.BodyId
import dittocad.model.document.EdgeAnchor
import dittocad.model.document.EdgePoint
import dittocad.model.document.EdgeReference
import dittocad.model.document.FaceReference
import dittocad.model.document.UsedEdge
import dittocad.model.evaluation.Volume
import dittocad.model.evaluation.curve
import dittocad.model.evaluation.point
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

        /**
         * What can be picked of [volumes] seen in [frame] about [middle]: each read off its solid where it stands, its
         * points and curves carried to where it is in the part, nothing laid out.
         */
        fun of(volumes: Map<BodyId, Volume>, frame: ViewFrame, middle: Vec3): ViewPicks {
            val edges = volumes.flatMap { (id, volume) -> named(id, volume) }
            fun seen(point: Vec3) = frame.seen(point, middle)
            val corners = edges.flatMap { (used, edge) ->
                listOf(
                    PickedCorner(seen(edge.ends.first()), EdgeAnchor(used, EdgePoint.FIRST)),
                    PickedCorner(seen(edge.ends.last()), EdgeAnchor(used, EdgePoint.LAST)),
                    PickedCorner(seen(edge.midpoint), EdgeAnchor(used, EdgePoint.MIDDLE)),
                ) + listOfNotNull(edge.circle?.let { PickedCorner(seen(it.frame.origin), EdgeAnchor(used, EdgePoint.CENTRE)) })
            }
            val straights = edges.filter { it.second.edge.curve is Line }.map { (used, edge) ->
                PickedStraight(seen(edge.ends.first()), seen(edge.ends.last()), used)
            }.filter { it.from.distanceTo(it.to) > SEEN_END_ON }
            val rounds = edges.mapNotNull { (used, edge) ->
                val circle = edge.circle ?: return@mapNotNull null
                if (abs(abs(circle.frame.z dot frame.toward) - 1.0) > SQUARE) return@mapNotNull null
                PickedRound(seen(circle.frame.origin), circle.radius, edge.edge.isClosed, used)
            }
            return ViewPicks(corners, straights, rounds)
        }

        /**
         * Each edge of [volume]'s solid between two faces, named by their names in name order and, where they share
         * several, its place among them in the order their middles lie in the part, as dimensions count them.
         */
        private fun named(id: BodyId, volume: Volume): List<Pair<UsedEdge, PartEdge>> {
            val body = volume.solid
            return body.faces.flatMap { face -> face.edges.map { it to face } }
                .groupBy({ it.first }, { it.second })
                .mapNotNull { (edge, faces) ->
                    val (first, second) = faces.map { it.name.value }.sorted().takeIf { it.size == 2 } ?: return@mapNotNull null
                    val pieces = volume.piecesBetween(first, second)
                    val used =
                        UsedEdge(id, EdgeReference(FaceReference(first), FaceReference(second)), pieces.indexOf(edge).coerceAtLeast(0))
                    used to PartEdge(edge, volume)
                }
        }

        private const val SEEN_END_ON = 1e-9
        private const val SQUARE = 1e-9
    }
}

/** The edges of [Volume.solid] between faces [first] and [second], in the order their middles lie in the part. */
private fun Volume.piecesBetween(first: String, second: String): List<Edge> =
    Blends.edgesBetween(solid, FaceName(first), FaceName(second)).map { it to point(it.midpoint) }
        .sortedWith(compareBy({ it.second.x }, { it.second.y }, { it.second.z })).map { it.first }

/** The edge [used] names among [volumes], read where it is in the part; null where it is not there. */
internal fun edgeIn(used: UsedEdge, volumes: Map<BodyId, Volume>): PartEdge? = volumes[used.body]?.let { volume ->
    volume.piecesBetween(used.edge.first.value, used.edge.second.value).getOrNull(used.piece)?.let { PartEdge(it, volume) }
}

/** [edge], of [volume]'s solid where it stands, read where it is in the part. */
internal class PartEdge(val edge: Edge, private val volume: Volume) {
    /** Its ends in the part, in the order of their coordinates, as dimensions name them first and last. */
    val ends: List<Vec3> = listOf(edge.startVertex.position, edge.endVertex.position).map(volume::point)
        .sortedWith(compareBy({ it.x }, { it.y }, { it.z }))

    val midpoint: Vec3 = volume.point(edge.midpoint)

    /** [point], of the solid where it stands, in the part. */
    fun point(point: Vec3): Vec3 = volume.point(point)

    /** Its curve, whole, in the part. */
    val curve: Curve by lazy { volume.curve(edge.curve) }

    /** Its circle in the part, where it is round. */
    val circle: Circle? get() = curve.takeIf { edge.curve is Circle } as? Circle
}
