package dittocad.ui

import dittocad.kernel.geometry.Line
import dittocad.kernel.math.Vec3
import dittocad.model.document.Anchor
import dittocad.model.document.BodyId
import dittocad.model.document.ConstructionPick
import dittocad.model.document.Direction
import dittocad.model.evaluation.centreAt
import dittocad.model.evaluation.edgePointAt
import dittocad.model.evaluation.laidOutView
import dittocad.model.evaluation.linkTo
import dittocad.model.evaluation.point
import dittocad.model.evaluation.pointAtCentroid
import dittocad.viewport.circleCentres
import dittocad.viewport.inPart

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
    fun throughCorners(session: Session, count: Int, runs: Direction = Direction.BOTH): ConstructionPick? {
        val picked = (session.view.selection as? Selection.Vertices)?.vertices?.takeIf { it.size == count } ?: return null
        val bodies = session.evaluation.bodies
        val places = picked.map { key -> key.inPart() to key.anchor(session.active, bodies.laidOutView()) }
        return named(session, places)?.let { ConstructionPick.Through(it, runs) }
    }

    /**
     * The line along the one straight edge [session] has picked, from its start, or the plane through it and the one
     * corner picked with it, linked to the edge's ends and the corner so it follows them as edits move them; null where
     * those are not all that is picked, or one has no lasting name.
     */
    fun throughEdge(session: Session, runs: Direction = Direction.BOTH): ConstructionPick? {
        val picked = session.view.selection
        val edge = picked.picks.edges.singleOrNull()?.takeIf { it.isAlong(Line::class) }?.let(session.view.shown::asDrawn) ?: return null
        val corner = picked.picks.vertices
        if (picked.picks.faces.isNotEmpty() || corner.size > 1 || session.pickedDatums().isNotEmpty()) return null
        val bodies = session.evaluation.bodies
        // Its ends in its part, where the features that name them stand.
        val (start, end) = edge.inPart(edge.startPosition) to edge.inPart(edge.endPosition)
        val on = edgePointAt(session.active, BodyId(edge.body), (start + end) / 2.0, LINKED, bodies.laidOutView())
        // The ends, each at whichever end of the edge's curve it lies at.
        val ends = on?.let { listOf(it.copy(along = 0.0), it.copy(along = 1.0)) }
            ?.sortedBy { anchor -> anchor.point(bodies.laidOutView())?.distanceTo(start) ?: Double.POSITIVE_INFINITY }
        val places = listOf(start to ends?.first(), end to ends?.last()) +
            corner.map { key -> key.inPart() to key.anchor(session.active, bodies.laidOutView()) }
        return named(session, places)?.let { ConstructionPick.Through(it, runs) }
    }

    /**
     * The point midway between the two corners [session] has picked, or at the middle of the one straight edge, linked to
     * them so it follows them as edits move them (regression case 532); a fixed point where what is picked has no lasting
     * name, as construction points have not; null where [ConstructionPicks.midpointOf] finds no midpoint.
     */
    fun linkedMidpointOf(session: Session): ConstructionPick? = ConstructionPicks.midpointOf(session)?.let { linkedMiddleOf(session, it) }

    /**
     * The point at the centroid of the three or more corners [session] has picked, or of the faces, linked to them as a
     * midpoint is; of points with no lasting name, a fixed point; null where [ConstructionPicks.centroidOf] finds no
     * centroid.
     */
    fun linkedCentroidOf(session: Session): ConstructionPick? = ConstructionPicks.centroidOf(session)?.let { centroid ->
        linkedFacesCentroid(session, centroid) ?: linkedMiddleOf(session, centroid)
    }

    /**
     * The point at the one corner [session] has picked, linked to the faces meeting there so it follows the corner as
     * edits move it; a fixed point where the corner has no lasting name, as a construction point has not; null where no
     * one point is picked.
     */
    fun linkedCornerOf(session: Session): ConstructionPick? {
        val point = session.pickedPoints().singleOrNull() ?: return null
        val corner = (session.view.selection as? Selection.Vertices)?.vertices?.singleOrNull()?.anchor(
            session.active,
            session.evaluation.bodies.laidOutView(),
        )
        return linkedAt(session, point, listOfNotNull(corner).takeIf { it.isNotEmpty() }?.let(ConstructionPick::Between))
    }

    /**
     * The point at the centre of the one round face, circle or arc edge [session] has picked, linked to it so it follows
     * it as edits move it or change its size (2026-11-20): an edge's by its centre; a round face's by the centres of the
     * circles bounding it, or else its centroid, whichever is found at the centre; a fixed point where neither is. Null
     * where [ConstructionPicks.centreOf] finds no centre.
     */
    fun linkedCentreOf(session: Session): ConstructionPick? {
        val centre = ConstructionPicks.centreOf(session) ?: return null
        val bodies = session.evaluation.bodies
        val part = session.active
        // The centre, where it is drawn, in the part of what is picked, where what names it stands.
        val (linked, own) = when (val picked = session.view.selection) {
            is Selection.Edges -> picked.edges.singleOrNull()?.let(session.view.shown::asDrawn)?.let { key ->
                val own = key.inPart(centre)
                centreAt(part, BodyId(key.body), own, bodies.laidOutView())?.let { ConstructionPick.Between(listOf(it)) } to own
            }
            is Selection.Faces -> picked.faces.singleOrNull()?.takeIf {
                toolOf(it.body) == null
            }?.let(session.view.shown::asDrawn)?.let { face ->
                val own = face.inPart(centre)
                val circles = face.circleCentres().map(face::inPart)
                    .fold(emptyList<Vec3>()) { kept, at -> if (kept.any { it.distanceTo(at) <= LINKED }) kept else kept + at }
                val rims = circles.map {
                    centreAt(part, BodyId(face.body), it, bodies.laidOutView())
                }.takeIf { null !in it }?.filterNotNull()
                listOfNotNull(
                    rims?.takeIf { it.isNotEmpty() }?.let(ConstructionPick::Between),
                    ConstructionPick.Centroid(listOf(linkTo(BodyId(face.body), face.name))),
                ).firstOrNull { found(session, it)?.let { at -> (at - own).length <= LINKED } == true } to own
            }
            else -> null
        } ?: (null to centre)
        return linkedAt(session, centre, linked, own)
    }

    // [linked] where it is found at [own], [point] in the part of what is picked, now; else a point fixed at [point].
    private fun linkedAt(session: Session, point: Vec3, linked: ConstructionPick?, own: Vec3 = point): ConstructionPick =
        linked?.takeIf { found(session, it)?.let { at -> (at - own).length <= LINKED } == true } ?: ConstructionPicks.pointAt(point)

    // Where the linked point [datum] is found among the bodies now; null where it is not.
    private fun found(session: Session, datum: ConstructionPick): Vec3? {
        val bodies = session.evaluation.bodies
        return when (datum) {
            is ConstructionPick.Between -> datum.ends.map {
                it.point(bodies.laidOutView()) ?: return null
            }.let { it.fold(Vec3.ZERO, Vec3::plus) / it.size.toDouble() }
            is ConstructionPick.Centroid -> runCatching { pointAtCentroid(datum, bodies.laidOutView()).at }.getOrNull()
            else -> null
        }
    }

    // The point at [centroid] of the faces picked, linked to them by how each was made, where they are found there again.
    private fun linkedFacesCentroid(session: Session, centroid: Vec3): ConstructionPick? {
        val faces = (session.view.selection as? Selection.Faces)?.faces?.takeIf { picked -> picked.none { toolOf(it.body) != null } }
        val linked = faces?.map { linkTo(BodyId(it.body), it.name) }?.distinct()?.let { ConstructionPick.Centroid(it) }
        val found = linked?.let { runCatching { pointAtCentroid(it, session.evaluation.bodies.laidOutView()).at }.getOrNull() }
        return linked?.takeIf { found != null && (found - centroid).length <= LINKED }
    }

    // The point at [middle] of the corners or the one straight edge picked, linked to them; else fixed there.
    private fun linkedMiddleOf(session: Session, middle: Vec3): ConstructionPick {
        val bodies = session.evaluation.bodies
        val part = session.active
        // The middle, where it is drawn, in the part of what is picked, where what names it stands.
        val (ends, own) = when (val picked = session.view.selection) {
            is Selection.Edges -> picked.edges.singleOrNull()?.let(session.view.shown::asDrawn)?.let { key ->
                val own = key.inPart(middle)
                edgePointAt(part, BodyId(key.body), own, LINKED, bodies.laidOutView())?.copy(along = HALF)?.let(::listOf) to own
            }
            is Selection.Vertices -> picked.vertices.map(session.view.shown::asDrawn).let { keys ->
                keys.map { it.anchor(part, bodies.laidOutView()) }.takeIf { null !in it }?.filterNotNull() to
                    (keys.firstOrNull()?.inPart(middle) ?: middle)
            }
            else -> null
        } ?: (null to middle)
        val linked = ends?.let { ConstructionPick.Between(it) }?.takeIf { between ->
            between.ends.mapNotNull { it.point(bodies.laidOutView()) }.takeIf { it.size == between.ends.size }
                ?.let { points -> (points.fold(Vec3.ZERO, Vec3::plus) / points.size.toDouble() - own).length <= LINKED } == true
        }
        return linked ?: ConstructionPicks.pointAt(middle)
    }

    // [places] where each anchor is found where it was picked, now; null where one is not.
    private fun named(session: Session, places: List<Pair<Vec3, Anchor?>>): List<Anchor>? {
        val bodies = session.evaluation.bodies
        val found = places.mapNotNull { (at, anchor) ->
            anchor?.takeIf {
                (it.point(bodies.laidOutView())?.distanceTo(at) ?: LINKED * 2) <=
                    LINKED
            }
        }
        return found.takeIf { it.size == places.size }
    }

    // How near a place found again must be to where it was picked.
    private const val LINKED = 1e-6
    private const val HALF = 0.5
}
