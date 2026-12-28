package dittocad.ui

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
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
import dittocad.model.evaluation.whole
import dittocad.viewport.EdgeKey
import dittocad.viewport.edgesWith
import dittocad.viewport.inPart
import dittocad.viewport.inPartAlong

/**
 * More construction ways linked to the model geometry they were placed from, by the link kinds every construction
 * uses, so each follows its picks as edits move them and stands after what made them (2026-11-20). Each gives the
 * linked datum only where it is found where the way placed its own; the way's own, fixed by numbers, stays otherwise.
 */
internal object LinkedWays {
    /** The point where the three flat faces picked meet, linked to them; [fixed] where they are not all that is picked. */
    fun whereFacesMeet(session: Session, at: Vec3, fixed: ConstructionPick): ConstructionPick {
        val faces = (session.view.selection as? Selection.Faces)?.faces
            ?.takeIf { picked -> picked.size == THREE && picked.all { it.isOn(Plane::class) && toolOf(it.body) == null } }
            ?: return fixed
        val corner = Anchor.Corner(session.active, faces.map { linkTo(BodyId(it.body), it.name) }.distinct(), listOf(at.x, at.y, at.z))
        return listOf(corner.whole(), corner).firstOrNull { found(session, it, at) }?.let { ConstructionPick.Between(listOf(it)) } ?: fixed
    }

    /** The line where the two flat faces picked meet along an edge they share, linked to its ends; [fixed] otherwise. */
    fun whereTwoFacesMeet(session: Session, fixed: ConstructionPick): ConstructionPick {
        val (a, b) = (session.view.selection as? Selection.Faces)?.faces
            ?.takeIf { picked -> picked.size == 2 && picked.all { it.isOn(Plane::class) } && picked[0].body == picked[1].body }
            ?: return fixed
        val edge = session.view.shown.asDrawn(a).edgesWith(b).firstOrNull { it.isAlong(Line::class) } ?: return fixed
        return ends(session, edge)?.let { ConstructionPick.Through(it, Direction.BOTH) } ?: fixed
    }

    /**
     * The plane through the two straight edges picked, linked to the first one's ends and the second one's end off its
     * line, in the order the way places it so it faces the same way; [fixed] where two edges are not all that is picked.
     */
    fun throughTwoEdges(session: Session, fixed: ConstructionPick): ConstructionPick {
        val (a, b) = (session.view.selection as? Selection.Edges)?.edges
            ?.takeIf { picked -> picked.size == 2 && picked.all { it.isAlong(Line::class) } }
            ?: return fixed
        val first = ends(session, a) ?: return fixed
        val other = ends(session, b) ?: return fixed
        val (start, end) = first.map { it.point(session.evaluation.bodies.laidOutView()) ?: return fixed }
        val along = (end - start).normalized()
        val third = other.maxBy { anchor ->
            anchor.point(session.evaluation.bodies.laidOutView())?.let { ((it - start) cross along).length }
                ?: 0.0
        }
        return ConstructionPick.Through(first + third)
    }

    /**
     * The plane of the one circle or arc edge picked, linked to its centre and two places along it, so it follows the
     * circle as edits move it; facing as the circle does; [fixed] where it is not found so.
     */
    fun ofCircle(session: Session, fixed: ConstructionPick): ConstructionPick = circlePlane(session) ?: fixed

    // The plane [ofCircle] places, where the circle is found again by its centre and two places along it; null otherwise.
    private fun circlePlane(session: Session): ConstructionPick? {
        val key = (session.view.selection as? Selection.Edges)?.edges?.singleOrNull()?.let(session.view.shown::asDrawn)
        val circle = key?.analytic as? Circle ?: return null
        val bodies = session.evaluation.bodies
        // The circle in its part, where what names it stands.
        val (origin, normal) = key.inPart(circle.frame.origin) to key.inPartAlong(circle.frame.z)
        val centre = centreAt(session.active, BodyId(key.body), origin, bodies.laidOutView())
        val on = edgePointAt(session.active, BodyId(key.body), key.inPart(key.midpoint), LINKED, bodies.laidOutView())
        val places = listOfNotNull(centre) + listOf(0.0, QUARTER).mapNotNull { along -> on?.copy(along = along) }
        val points = places.mapNotNull { it.point(bodies.laidOutView()) }.takeIf { it.size == THREE && it[0].distanceTo(origin) <= LINKED }
            ?: return null
        val facing = ((points[1] - points[0]) cross (points[2] - points[0])) dot normal
        return ConstructionPick.Through(if (facing > 0) places else listOf(places[0], places[2], places[1]))
    }

    // The two ends of straight edge [key], each named by the faces the edge parts, in the order its curve runs.
    private fun ends(session: Session, key: EdgeKey): List<Anchor.OnEdge>? {
        val bodies = session.evaluation.bodies
        // Its ends in its part, where the features that name them stand.
        val drawn = session.view.shown.asDrawn(key)
        val (start, end) = drawn.inPart(drawn.startPosition) to drawn.inPart(drawn.endPosition)
        val on = edgePointAt(session.active, BodyId(key.body), (start + end) / 2.0, LINKED, bodies.laidOutView()) ?: return null
        val both = listOf(on.copy(along = 0.0), on.copy(along = 1.0))
            .sortedBy { anchor -> anchor.point(bodies.laidOutView())?.distanceTo(start) ?: Double.POSITIVE_INFINITY }
        val found = both.map { it.point(bodies.laidOutView()) ?: return null }
        return both.takeIf { found[0].distanceTo(start) <= LINKED && found[1].distanceTo(end) <= LINKED }
    }

    // Whether [anchor] is found at [at] now.
    private fun found(session: Session, anchor: Anchor, at: Vec3): Boolean =
        anchor.point(session.evaluation.bodies.laidOutView())?.let { it.distanceTo(at) <= LINKED } == true

    // How near a place found again must be to where it was picked; a quarter of the way round a circle; three faces.
    private const val LINKED = 1e-6
    private const val QUARTER = 0.25
    private const val THREE = 3
}
