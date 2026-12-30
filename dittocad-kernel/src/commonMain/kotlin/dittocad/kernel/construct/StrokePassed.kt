package dittocad.kernel.construct

import dittocad.kernel.boolean.Booleans
import dittocad.kernel.geometry.BSplineCurve
import dittocad.kernel.geometry.BSplineSurface
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.sweepWay
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec2
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Body
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.carriedBody
import dittocad.kernel.topology.facesSince
import dittocad.kernel.topology.locate
import dittocad.kernel.topology.over
import kotlin.math.abs

/**
 * A free-form strip square to the two flat faces along it, as a side of a raised or sunk letter, offset clean through the
 * stroke it stands on, or the gap it faces: nothing is left to stand where it lands, so the walls at its ends close the
 * body by themselves. What the strip passes is added or cut as a prism between those two walls. Its far side shows
 * nowhere, so it need not be the strip's offset, which folds over itself where the strip bends tighter than it goes.
 */
internal class StrokePassed(private val body: Body, private val face: Face, private val tolerance: Tolerance) {
    private val fit = tolerance.over(body)

    /**
     * The strip's outline on one of its flat faces, [curve] in [frame]: the way its face looks where it starts and ends,
     * and points of the face half way up with the way it looks there.
     */
    private class Outline(
        val frame: Frame,
        val height: Double,
        val curve: BSplineCurve,
        val out: Pair<Vec2, Vec2>,
        val along: List<Pair<Vec3, Vec3>>,
    ) {
        val start = curve.points.first().let { Vec2(it.x, it.y) }
        val end = curve.points.last().let { Vec2(it.x, it.y) }
    }

    fun moved(distance: Double): Body? {
        val outline = outline() ?: return null
        // Where the walls cross before they are [distance] long, the strip has passed all that lies between them there.
        val crossing = crossing(outline, distance)
        val made = if (crossing != null || passes(outline, distance)) laid(outline, distance, crossing) else null
        val left = made?.facesSince(body).orEmpty().filter { it.name.value.startsWith(PASSED) }
        return made?.takeIf { left.all { wallOf(outline, it) } }?.let { named(it, left) }
    }

    /** Whether the strip offset lies clear of the body where it goes in, or within it where it goes out: none of it is left to see. */
    private fun passes(outline: Outline, distance: Double): Boolean {
        val wanted = if (distance > 0.0) Containment.INSIDE else Containment.OUTSIDE
        return outline.along.all { (p, way) -> body.locate(p + way * distance, fit) == wanted }
    }

    /** The body with what the strip passes added or cut: all between it, the walls at its ends and where those [crossing] or end. */
    private fun laid(outline: Outline, distance: Double, crossing: Vec2?): Body? {
        val (a, b) = outline.out
        val far = crossing?.let(::listOf) ?: listOf(outline.start + a * distance, outline.end + b * distance)
        val sides = (far + outline.end).map(Segment::LineTo) + Segment.CurveTo(outline.start, outline.curve.reversed())
        val profile = Profile(ProfileLoop.Path(outline.start, sides))
        val tool = Solids.extrude(profile, outline.frame, outline.height, PASSED, tolerance).orNull() ?: return null
        return (if (distance > 0.0) Booleans.union(body, tool, tolerance) else Booleans.subtract(body, tool, tolerance)).orNull()
    }

    /** [made] with the walls [left] of the volume named for the strip they come of. */
    private fun named(made: Body, left: List<Face>): Body {
        if (left.isEmpty()) return made
        val replaced = left.associateWith { side ->
            listOf(Face(side.surface, side.forward, side.loops, FaceName(face.name.value + side.name.value), side.origins + face.name))
        }
        return if (made.motion == null) {
            carriedBody(made, replaced, emptyList())
        } else {
            Body(made.faces.map { replaced[it]?.single() ?: it }, made.motion)
        }
    }

    /** Whether [side], left of the volume, is the wall at either end of the strip: flat, through that end. */
    private fun wallOf(outline: Outline, side: Face): Boolean {
        val plane = side.surface as? Plane ?: return false
        val ends = listOf(outline.start, outline.end).map { outline.frame.toWorld(Vec3(it.x, it.y, 0.0)) }
        val upright = abs(plane.frame.z dot outline.frame.z) <= fit.angular
        return upright && ends.any { abs((it - plane.frame.origin) dot plane.frame.z) <= fit.linear }
    }

    /** Where the walls at the strip's two ends cross, square to it there, no further from either end than [distance]. */
    private fun crossing(outline: Outline, distance: Double): Vec2? {
        val (start, end) = outline.start to outline.end
        val (a, b) = outline.out.first * distance to outline.out.second * distance
        val spread = a cross b
        val along = end - start
        val parts = listOf(along cross b, along cross a).map { it / spread }
        return if (parts.all { it > 0.0 && it <= 1.0 }) start + a * parts.first() else null
    }

    private fun outline(): Outline? {
        val uses = face.takeIf { it.surface is BSplineSurface }?.loops?.singleOrNull()?.coedges.orEmpty()
        val (ends, rims) = uses.map { it.edge }.partition { it.curve is Line }
        return if (ends.size == 2 && rims.size == 2) between(rims, ends) else null
    }

    /** The outline between [rims], where the strip stands square on two flat faces, its two [ends] straight up from one to the other. */
    private fun between(rims: List<Edge>, ends: List<Edge>): Outline? {
        val rim = rims.firstOrNull { it.curve is BSplineCurve } ?: return null
        val curve = rim.curve as BSplineCurve
        val rise = ends.map { rising(it, rim) }
        val up = rise.first().normalized()
        val square = sweptAlong(rims, up) && rims.all { flatAcross(it, up) } && rise.all { along(it.normalized(), up) }
        if (!square || rim.start != curve.from || rim.end != curve.to) return null
        val frame = Frame.fromZ(rim.startVertex.position, up)
        val look = { p: Vec3 -> frame.flat(face.normalAt(p)).let { it * (1.0 / it.length) } }
        val stretches = curve.knots.distinct().zipWithNext { a, b -> (a + b) / 2.0 }
        val along = stretches.map { curve.point(it) + rise.first() / 2.0 }.map { it to face.normalAt(it) }
        val points = curve.points.map { p -> frame.flat(p - frame.origin).let { Vec3(it.x, it.y, 0.0) } }
        val flat = BSplineCurve(curve.degree, curve.knots, points, curve.weights)
        return Outline(frame, rise.first().length, flat, look(curve.point(rim.start)) to look(curve.point(rim.end)), along)
    }

    // A file can write one rim as a conic and the other as a spline of the same sweep.
    private fun sweptAlong(rims: List<Edge>, up: Vec3): Boolean =
        rims.all { it.curve is BSplineCurve } || (face.surface as BSplineSurface).sweepWay(fit)?.let { along(it, up) } == true

    /** Whether a flat face square to [up] meets the strip along [rim]. */
    private fun flatAcross(rim: Edge, up: Vec3): Boolean =
        body.facesOn(rim).any { beside -> beside !== face && (beside.surface as? Plane)?.let { along(it.frame.z, up) } == true }

    private fun Frame.flat(way: Vec3): Vec2 = Vec2(way dot x, way dot y)

    /** The way from [rim] along [end], an edge of the strip that starts or ends on it. */
    private fun rising(end: Edge, rim: Edge): Vec3 {
        val way = end.endVertex.position - end.startVertex.position
        return if (end.startVertex === rim.startVertex || end.startVertex === rim.endVertex) way else -way
    }

    private fun along(a: Vec3, b: Vec3): Boolean = (a cross b).length <= fit.angular

    private companion object {
        /** What the volume's faces are called: after every other name, so that a face one of them is joined to keeps its own. */
        const val PASSED = "~through"
    }
}
