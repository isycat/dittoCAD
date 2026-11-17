package dittocad.ui

import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec3
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.Datum
import dittocad.model.document.Direction
import dittocad.model.evaluation.cornerAt
import dittocad.model.evaluation.edgePointAt
import dittocad.model.evaluation.linkTo
import dittocad.model.evaluation.point
import dittocad.model.evaluation.pointAtCentroid

/**
 * Construction lines and planes placed from corners and straight edges picked, linked to them by the faces each lies
 * on, as a snap names them, so they follow them as edits move them (the brief's stable references, format 97). Null
 * wherever what is picked has no lasting name, as a construction point has not: [ConstructionPicks] then places one by
 * numbers.
 */
internal object LinkedConstruction {
    /**
     * The line through the [count] corners [session] has picked, or the plane through three, linked to them so it
     * follows them as edits move them; null where those corners are not all that is picked, or one has no lasting name.
     */
    fun throughCorners(session: Session, count: Int, runs: Direction = Direction.BOTH): Datum? {
        val picked = (session.view.selection as? Selection.Vertices)?.vertices?.takeIf { it.size == count } ?: return null
        val bodies = session.evaluation.bodies
        val places = picked.map { key ->
            key.vertex.position to cornerAt(session.active, BodyId(key.body), key.vertex.position, bodies)
        }
        return named(session, places)?.let { Datum.Through(it, runs) }
    }

    /**
     * The line along the one straight edge [session] has picked, from its start, or the plane through it and the one
     * corner picked with it, linked to the edge's ends and the corner so it follows them as edits move them; null where
     * those are not all that is picked, or one has no lasting name.
     */
    fun throughEdge(session: Session, runs: Direction = Direction.BOTH): Datum? {
        val picked = session.view.selection
        val edge = picked.picks.edges.singleOrNull()?.takeIf { it.edge.curve is Line } ?: return null
        val corner = picked.picks.vertices
        if (picked.picks.faces.isNotEmpty() || corner.size > 1 || session.pickedDatums().isNotEmpty()) return null
        val bodies = session.evaluation.bodies
        val (start, end) = edge.edge.startVertex.position to edge.edge.endVertex.position
        val on = edgePointAt(session.active, BodyId(edge.body), (start + end) / 2.0, LINKED, bodies)
        // The ends, each at whichever end of the edge's curve it lies at.
        val ends = on?.let { listOf(it.copy(along = 0.0), it.copy(along = 1.0)) }
            ?.sortedBy { anchor -> anchor.point(bodies)?.distanceTo(start) ?: Double.POSITIVE_INFINITY }
        val places = listOf(start to ends?.first(), end to ends?.last()) +
            corner.map { key -> key.vertex.position to cornerAt(session.active, BodyId(key.body), key.vertex.position, bodies) }
        return named(session, places)?.let { Datum.Through(it, runs) }
    }

    /**
     * The point midway between the two corners [session] has picked, or at the middle of the one straight edge, linked to
     * them so it follows them as edits move them (owner report 532); a fixed point where what is picked has no lasting
     * name, as construction points have not; null where [ConstructionPicks.midpointOf] finds no midpoint.
     */
    fun linkedMidpointOf(session: Session): Datum? = ConstructionPicks.midpointOf(session)?.let { linkedMiddleOf(session, it) }

    /**
     * The point at the centroid of the three or more corners [session] has picked, or of the faces, linked to them as a
     * midpoint is; of points with no lasting name, a fixed point; null where [ConstructionPicks.centroidOf] finds no
     * centroid.
     */
    fun linkedCentroidOf(session: Session): Datum? = ConstructionPicks.centroidOf(session)?.let { centroid ->
        linkedFacesCentroid(session, centroid) ?: linkedMiddleOf(session, centroid)
    }

    // The point at [centroid] of the faces picked, linked to them by how each was made, where they are found there again.
    private fun linkedFacesCentroid(session: Session, centroid: Vec3): Datum? {
        val faces = (session.view.selection as? Selection.Faces)?.faces?.takeIf { picked -> picked.none { toolOf(it.body) != null } }
        val linked = faces?.map { linkTo(BodyId(it.body), it.face.name) }?.distinct()?.let { Datum.Centroid(it) }
        val found = linked?.let { runCatching { pointAtCentroid(it, session.evaluation.bodies).at }.getOrNull() }
        return linked?.takeIf { found != null && (found - centroid).length <= LINKED }
    }

    // The point at [middle] of the corners or the one straight edge picked, linked to them; else fixed there.
    private fun linkedMiddleOf(session: Session, middle: Vec3): Datum {
        val bodies = session.evaluation.bodies
        val part = session.active
        val ends = when (val picked = session.view.selection) {
            is Selection.Edges -> picked.edges.singleOrNull()?.let { key ->
                edgePointAt(part, BodyId(key.body), middle, LINKED, bodies)?.copy(along = HALF)?.let(::listOf)
            }
            is Selection.Vertices -> picked.vertices.map { key ->
                cornerAt(part, BodyId(key.body), key.vertex.position, bodies)
            }.takeIf { null !in it }?.filterNotNull()
            else -> null
        }
        val linked = ends?.let { Datum.Between(it) }?.takeIf { between ->
            between.ends.mapNotNull { it.point(bodies) }.takeIf { it.size == between.ends.size }
                ?.let { points -> (points.fold(Vec3.ZERO, Vec3::plus) / points.size.toDouble() - middle).length <= LINKED } == true
        }
        return linked ?: ConstructionPicks.pointAt(middle)
    }

    // [places] where each anchor is found where it was picked, now; null where one is not.
    private fun named(session: Session, places: List<Pair<Vec3, Anchor?>>): List<Anchor>? {
        val bodies = session.evaluation.bodies
        val found = places.mapNotNull { (at, anchor) -> anchor?.takeIf { (it.point(bodies)?.distanceTo(at) ?: LINKED * 2) <= LINKED } }
        return found.takeIf { it.size == places.size }
    }

    // How near a place found again must be to where it was picked.
    private const val LINKED = 1e-6
    private const val HALF = 0.5
}
