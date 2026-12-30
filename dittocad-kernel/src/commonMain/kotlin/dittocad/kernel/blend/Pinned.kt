package dittocad.kernel.blend

import dittocad.kernel.geometry.Circle
import dittocad.kernel.geometry.Cone
import dittocad.kernel.geometry.Cylinder
import dittocad.kernel.geometry.Line
import dittocad.kernel.geometry.Plane
import dittocad.kernel.geometry.Sphere
import dittocad.kernel.geometry.Tolerance
import dittocad.kernel.geometry.Torus
import dittocad.kernel.math.Frame
import dittocad.kernel.math.Vec3
import dittocad.kernel.topology.Coedge
import dittocad.kernel.topology.Containment
import dittocad.kernel.topology.Edge
import dittocad.kernel.topology.Face
import dittocad.kernel.topology.FaceName
import dittocad.kernel.topology.Vertex
import dittocad.kernel.topology.locate
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The ball of a fillet of a cylinder's or torus's own [radius] along an edge where a slanted plane or a cone meets it:
 * a ball touching a cylinder from its axis's side has its centre on the axis, and one touching a torus from its tube's
 * centre side has its centre on the torus's centre circle; a radius off the other face it is pinned to the one point
 * there. It touches that face at the [apex] alone, as a square top's ball does ([Rim.closesToApex]).
 */
internal class Pinned private constructor(
    /** The cylinder or torus face the pinned ball rolls on. */
    val wall: Face,
    /** The meridian frame, its z the axis or spine tangent, turned so the edge runs counterclockwise round it. */
    val frame: Frame,
    val radius: Double,
    /** A radius along the axis from the ball's centre, away from the wall. */
    val level: Vec3,
    /** The pinned ball's exact centre. */
    val centre: Vec3,
    val apex: Vec3,
    /** Whether [wall] is a torus rather than a cylinder. */
    val onTorus: Boolean = false,
) {
    /** The edge between [top] and the cylinder [wall], where they meet at [at]. */
    private class CylinderMeeting(val edge: Edge, val top: Pair<Face, Coedge>, val wall: Pair<Face, Coedge>, val tolerance: Tolerance) {
        val cylinder = wall.first.surface as Cylinder
        val axis = cylinder.frame.z
        val at = edge.curve.point((edge.start + edge.end) / 2)
        val normal = top.first.normalAt(at)

        /** How fast the top's distance changes along the axis; none where the top is square to it or runs along it. */
        val slant = (normal dot axis).takeIf { abs(it) > tolerance.angular && (normal cross axis).length > tolerance.angular }

        /** Round a convex wall the ball lies in the solid, a radius inside the top (-1); round a concave one, outside it (1). */
        val side = (at - cylinder.frame.origin).let { it - axis * (it dot axis) }.let {
            if ((wall.first.normalAt(at) dot it) > 0.0) -1.0 else 1.0
        }

        /** Whether the edge turns the way the wall does, as it must for the ball to be pinned: none rounds a post's foot. */
        val turnsWithWall: Boolean get() {
            val travel = edge.curve.derivative((edge.start + edge.end) / 2) * (if (top.second.forward) 1.0 else -1.0)
            return (((normal cross travel) dot wall.first.normalAt(at)) < 0.0) == (side < 0.0)
        }

        fun pinned(size: Double): Pinned? {
            val rate = slant?.takeIf { turnsWithWall } ?: return null
            val centre = centreAt(axis dot (at - cylinder.frame.origin), side * size, rate) ?: return null
            val apex = top.first.surface.point(top.first.surface.parameters(centre))
            val up = if (((centre - at) dot axis) > 0.0) 1.0 else -1.0
            // The frame the edge runs round counterclockwise, as a circle's own does.
            val start = edge.curve.point(edge.start)
            val counter = ((axis cross (start - cylinder.frame.origin)) dot edge.curve.derivative(edge.start)) > 0.0
            val frame = cylinder.frame.let { if (counter) it else Frame(it.origin, it.x, -it.y) }
            return Pinned(wall.first, frame, cylinder.radius, centre - axis * (up * size), centre, apex)
        }

        /**
         * The point on the axis that lies [offset] off the top along its outward normal, found from the height [from]
         * along the axis by Newton's steps: the distance runs linearly along the axis for a plane, and nearly so for a
         * cone, at the rate [slant] where the axis meets the top.
         */
        private fun centreAt(from: Double, offset: Double, slant: Double): Vec3? {
            val face = top.first
            val sign = if (face.forward) 1.0 else -1.0
            val off = { t: Double -> face.surface.signedDistance(cylinder.frame.origin + axis * t) * sign - offset }
            val step = abs(offset) * STEP
            val limit = tolerance.linear * CLOSE
            var t = from - off(from) / slant
            repeat(STEPS) {
                val value = off(t)
                if (abs(value) <= limit) return cylinder.frame.origin + axis * t
                val rate = (off(t + step) - off(t - step)) / (2 * step)
                if (abs(rate) <= tolerance.angular) return null
                t -= value / rate
            }
            return null
        }
    }

    /** The edge between [top] and the torus [wall], whose tube's centre circle pins a ball of the torus's minor radius. */
    private class TorusMeeting(val edge: Edge, val top: Pair<Face, Coedge>, val wall: Pair<Face, Coedge>, val tolerance: Tolerance) {
        val torus = wall.first.surface as Torus
        val spine = Circle(torus.frame, torus.major)
        val midT = (edge.start + edge.end) / 2
        val at = edge.curve.point(midT)
        val normal = top.first.normalAt(at)
        val phiAt = spine.parameter(at)
        val tubeAt = spine.point(phiAt)
        val side = if ((wall.first.normalAt(at) dot (at - tubeAt)) > 0.0) -1.0 else 1.0

        val turnsWithWall: Boolean get() {
            val travel = edge.curve.derivative(midT) * (if (top.second.forward) 1.0 else -1.0)
            return (((normal cross travel) dot wall.first.normalAt(at)) < 0.0) == (side < 0.0)
        }

        fun pinned(size: Double): Pinned? {
            if (!turnsWithWall) return null
            val centre = centreAt(side * size) ?: return null
            if (((centre - torus.frame.origin) dot (tubeAt - torus.frame.origin)) <= 0.0) return null
            val apex = top.first.surface.point(top.first.surface.parameters(centre))
            val radial = ((centre - torus.frame.origin) - torus.frame.z * ((centre - torus.frame.origin) dot torus.frame.z)).normalized()
            val tangent = (torus.frame.z cross radial).normalized()
            val tanAt = spine.derivative(phiAt).normalized()
            val counter = ((tanAt cross (at - tubeAt)) dot edge.curve.derivative(midT)) > 0.0
            val axis = if (counter) tangent else -tangent
            val frame = Frame(centre, radial, axis cross radial)
            val start = edge.curve.point(edge.start)
            val wallTravel = edge.curve.derivative(edge.start).normalized() * (if (wall.second.forward) 1.0 else -1.0)
            val intoWall = wall.first.normalAt(start) cross wallTravel
            val up = if ((intoWall dot axis) > 0.0) 1.0 else -1.0
            return Pinned(wall.first, frame, torus.minor, centre - axis * (up * size), centre, apex, onTorus = true)
        }

        private fun centreAt(offset: Double): Vec3? = when (val surface = top.first.surface) {
            is Plane -> torus.centreAt(surface, normal, offset, tubeAt, tolerance)
            else -> phiAtOffset(offset)?.let(spine::point)
        }

        private fun phiAtOffset(offset: Double): Double? {
            val face = top.first
            val sign = if (face.forward) 1.0 else -1.0
            val off = { phi: Double -> face.surface.signedDistance(spine.point(phi)) * sign - offset }
            val minRate = tolerance.angular * torus.major
            val startRate = normal dot spine.derivative(phiAt)
            if (abs(startRate) <= minRate) return null
            val step = STEP
            val limit = tolerance.linear * CLOSE
            var phi = phiAt - off(phiAt) / startRate
            var found: Double? = null
            var stepIndex = 0
            while (stepIndex < STEPS && found == null) {
                val value = off(phi)
                if (abs(value) <= limit) {
                    found = phi
                } else {
                    val rate = (off(phi + step) - off(phi - step)) / (2 * step)
                    if (abs(rate) <= minRate) break
                    phi -= value / rate
                }
                stepIndex++
            }
            return found
        }
    }

    companion object {
        /**
         * The pinned ball of a fillet [section] of [edge] between a cylinder or torus of its radius and a slanted plane
         * or a cone; null for any other edge, or a top square to a cylinder's axis, which a [Rim] builds round its circle.
         */
        fun of(edge: Edge, uses: List<Pair<Face, Coedge>>, section: Section, tolerance: Tolerance): Pinned? {
            val round = (section as? Section.Round)?.takeUnless { it.varies || edge.isClosed || uses.size != 2 } ?: return null
            return ofCylinder(edge, uses, round.radius, tolerance) ?: ofTorus(edge, uses, round.radius, tolerance)
        }

        private fun ofCylinder(edge: Edge, uses: List<Pair<Face, Coedge>>, radius: Double, tolerance: Tolerance): Pinned? {
            val cylinder = uses.singleOrNull { it.first.surface is Cylinder } ?: return null
            val top = uses.first { it !== cylinder }.takeIf { it.first.surface is Plane || it.first.surface is Cone } ?: return null
            return CylinderMeeting(edge, top, cylinder, tolerance)
                .takeIf { abs((cylinder.first.surface as Cylinder).radius - radius) <= tolerance.linear }
                ?.pinned(radius)
        }

        private fun ofTorus(edge: Edge, uses: List<Pair<Face, Coedge>>, radius: Double, tolerance: Tolerance): Pinned? {
            val torus = uses.singleOrNull { it.first.surface is Torus } ?: return null
            val top = uses.first { it !== torus }.takeIf { it.first.surface is Plane || it.first.surface is Cone } ?: return null
            return TorusMeeting(edge, top, torus, tolerance)
                .takeIf { abs((torus.first.surface as Torus).minor - radius) <= tolerance.linear }
                ?.pinned(radius)
        }

        internal const val STEPS = 32
        private const val STEP = 1e-3

        /** How far inside the linear tolerance the centre's distance is settled. */
        private const val CLOSE = 1e-3
    }
}

private class PinnedCorner(val vertex: Vertex, val arc: Rim, val onPlane: Vertex, val faces: List<Face>)

/**
 * A pinned ball ([Rim.closesToApex]) ending alone where its edge runs on smoothly into an unblended edge: eased out
 * along a straight planar continuation ([fadedPinned]), or closed by a planar cap through its apex, wall contact and
 * corner vertex where the wall's border edge lies in that plane ([cappedPinned]).
 */
internal fun Corners.pinnedEnd(vertex: Vertex, arc: Rim, turns: List<Turn>, edges: List<Edge>, faces: List<Face>): Joint? {
    val apex = arc.apex?.takeIf { arc.closesToApex } ?: return null
    val triple = faces.size == CORNER_FACES && edges.size == CORNER_FACES
    return if (!triple) {
        null
    } else {
        val corner = PinnedCorner(vertex, arc, apex, faces)
        fadedPinned(corner, edges) ?: cappedPinned(corner, turns, edges)
    }
}

private fun Corners.fadedPinned(corner: PinnedCorner, edges: List<Edge>): Joint? {
    val plane = corner.arc.plane.takeIf { it.surface is Plane } ?: return null
    val z = corner.faces.single { it !== plane && it !== corner.arc.wall }.takeIf { it.surface is Plane } ?: return null
    val at = corner.vertex.position
    val smooth = (z.normalAt(at) - corner.arc.wall.normalAt(at)).length <= SMOOTH
    val tangent = { e: Edge -> e.curve.derivative(e.parameterOf(at)).normalized() }
    val onward = edges.takeIf { smooth }?.singleOrNull {
        it !== corner.arc.edge && it.curve is Line && (tangent(it) cross tangent(corner.arc.edge)).length <= SMOOTH
    } ?: return null
    val g = edges.single { it !== corner.arc.edge && it !== onward }
    val onWall = Vertex(corner.arc.wallContactAt(g, at))
    val stretch = if (g.distanceTo(onWall.position) > fit.linear) null else fadedStretch(corner, plane to z, onward, onWall)
    return stretch?.let { fadedJoint(corner, plane to z, g to onward, onWall, it) }
}

private fun Corners.fadedStretch(corner: PinnedCorner, sides: Pair<Face, Face>, onward: Edge, onWall: Vertex): EasedStretch? {
    val (plane, z) = sides
    val nPlane = (plane.surface as Plane).frame.z.let { if ((it dot (corner.arc.ballCentre - corner.onPlane.position)) < 0.0) -it else it }
    val nSide = (z.surface as Plane).frame.z.let { if ((it dot (corner.arc.ballCentre - onWall.position)) < 0.0) -it else it }
    val denom = 1.0 + (nPlane dot nSide)
    if (denom <= tolerance.angular) return null
    val lay = Lay((nPlane + nSide) / denom, 0.0, corner.arc.convex)
    val start = onward.curve.parameter(corner.arc.ballCentre)
    val round = roundRoom(onward, corner.arc.edge, corner.vertex)
    val ease = Ease(corner.arc.size, 0.0, runOutRoom(onward, corner.arc.edge, corner.vertex, corner.arc.size), roundRoom = round)
    return EasedStretch(onward, corner.vertex, sides, corner.arc.section, ease, lay, start).takeIf {
        it.fits &&
            it.onPlane.point(it.start).distanceTo(corner.onPlane.position) <= fit.linear &&
            it.onSide.point(it.start).distanceTo(onWall.position) <= fit.linear &&
            onward.distanceTo(onward.curve.point(it.end)) <= fit.linear
    }
}

private fun Corners.fadedJoint(
    corner: PinnedCorner,
    sides: Pair<Face, Face>,
    rail: Pair<Edge, Edge>,
    onWall: Vertex,
    stretch: EasedStretch,
): Joint {
    val (plane, z) = sides
    val (g, onward) = rail
    val out = Vertex(onward.curve.point(stretch.end))
    val at = corner.vertex.position
    val atBlend = corner.arc.sectionAt(corner.onPlane, onWall, at)
    val alongPlane = along(stretch.onPlane, corner.onPlane, out, at)
    val alongSide = along(stretch.onSide, onWall, out, at)
    return Joint(
        ends = mapOf(g to onWall, onward to out),
        contacts = mapOf((corner.arc.edge to plane) to corner.onPlane, (corner.arc.edge to corner.arc.wall) to onWall),
        links = mapOf(plane to listOf(alongPlane), z to listOf(alongSide)),
        blendEnds = mapOf(corner.arc.edge to listOf(atBlend)),
        corners = listOf(stretch.face(alongPlane, alongSide, listOf(atBlend), cornerName(corner.faces))),
    )
}

private fun Corners.cappedPinned(corner: PinnedCorner, turns: List<Turn>, edges: List<Edge>): Joint? {
    val plane = corner.arc.plane.takeIf { it.surface is Plane } ?: return null
    val sphere = corner.arc.surface as? Sphere ?: return null
    val z = corner.faces.single { it !== plane && it !== corner.arc.wall }
    val g = borderBetween(corner, z, turns, edges) ?: return null
    val at = corner.vertex.position
    val onWall = Vertex(corner.arc.wallContactAt(g, at))
    val contactsOk = g.distanceTo(onWall.position) <= fit.linear && plane.locate(corner.onPlane.position, fit) != Containment.OUTSIDE
    val cap = if (contactsOk) capPlaneFor(corner, onWall) else null
    val toWall = cap?.let { along(g.curve, onWall, corner.vertex, at) }
        ?.takeIf { edge -> edge.samples(Pinned.STEPS).all { abs(cap.signedDistance(it)) <= fit.linear } }
    val capArc = if (cap != null && toWall != null) capArcOn(sphere, cap, corner, onWall) else null
    return if (cap != null && toWall != null && capArc != null) {
        cappedJoint(corner, z, g, onWall, Triple(cap, capArc, toWall))
    } else {
        null
    }
}

private fun Corners.borderBetween(corner: PinnedCorner, z: Face, turns: List<Turn>, edges: List<Edge>): Edge? {
    val at = corner.vertex.position
    val smooth = (z.normalAt(at) - corner.arc.wall.normalAt(at)).length <= SMOOTH
    return edges.takeIf { smooth }?.singleOrNull { e ->
        e !== corner.arc.edge &&
            turns.count { (it.arriving.edge === e || it.leaving.edge === e) && (it.face === corner.arc.wall || it.face === z) } == 2
    }
}

private fun Corners.capPlaneFor(corner: PinnedCorner, onWall: Vertex): Plane? {
    val cross = (onWall.position - corner.onPlane.position) cross (corner.vertex.position - corner.onPlane.position)
    if (cross.length <= tolerance.linear * tolerance.linear) return null
    val into = if (corner.vertex === corner.arc.edge.startVertex) {
        corner.arc.edge.curve.derivative(corner.arc.edge.start).normalized()
    } else {
        -corner.arc.edge.curve.derivative(corner.arc.edge.end).normalized()
    }
    val normal = cross.normalized().let { if ((it dot into) < 0.0) -it else it }
    return Plane(Frame.fromZ(corner.onPlane.position, normal))
}

private fun Corners.capArcOn(sphere: Sphere, cap: Plane, corner: PinnedCorner, onWall: Vertex): Edge? {
    val normal = cap.frame.z
    val centre = sphere.frame.origin
    val origin = centre - normal * ((centre - corner.onPlane.position) dot normal)
    val radius = origin.distanceTo(corner.onPlane.position)
    val fits = radius > tolerance.linear && abs(origin.distanceTo(onWall.position) - radius) <= fit.linear
    return if (fits) along(Circle(Frame.fromZ(origin, normal), radius), corner.onPlane, onWall, corner.vertex.position) else null
}

private fun Corners.cappedJoint(corner: PinnedCorner, z: Face, g: Edge, onWall: Vertex, capEdges: Triple<Plane, Edge, Edge>): Joint {
    val (capPlane, capArc, toWall) = capEdges
    val at = corner.vertex.position
    val toPlane = segment(corner.vertex, corner.onPlane)
    val forward = ((capArc.midpoint - at) dot (corner.arc.plane.normalAt(at) + corner.arc.wall.normalAt(at))) < 0.0
    val capName = FaceName(corner.faces.map { it.name.value }.sorted().joinToString("|", "$name[", "].end"))
    val capFace = Face(capPlane, forward, listOf(closedLoop(listOf(capArc, toWall, toPlane), capPlane, forward)), capName)
    return Joint(
        ends = mapOf(g to onWall),
        contacts = mapOf((corner.arc.edge to corner.arc.plane) to corner.onPlane, (corner.arc.edge to corner.arc.wall) to onWall),
        links = mapOf(corner.arc.plane to listOf(toPlane), z to listOf(toWall)),
        blendEnds = mapOf(corner.arc.edge to listOf(capArc)),
        corners = listOf(capFace),
    )
}

// The chord lies across the projected normal. Its nearer end stays on the original side of the diameter.
internal fun Torus.centreAt(plane: Plane, normal: Vec3, offset: Double, near: Vec3, tolerance: Tolerance): Vec3? =
    Circle(frame, major).nearCrossing(plane, normal, offset, near, tolerance)

internal fun Circle.nearCrossing(plane: Plane, normal: Vec3, offset: Double, near: Vec3, tolerance: Tolerance): Vec3? {
    val (origin, axis) = frame.origin to frame.z
    val projection = normal - axis * (normal dot axis)
    if (projection.length <= tolerance.angular) return null
    val along = projection.normalized()
    val across = axis cross along
    val sideOfAxis = (near - origin) dot across
    val distance = (((plane.frame.origin - origin) dot normal) + offset) / projection.length
    if (abs(sideOfAxis) <= tolerance.angular * radius || abs(distance) > radius) return null
    val half = sqrt((radius - distance) * (radius + distance))
    return origin + along * distance + across * (if (sideOfAxis > 0.0) half else -half)
}
